import { firstValueFrom, finalize, Subscription, take, timeout } from 'rxjs';
import { CardDeliveryTracker, managerCardDelivery, deliveryOperationMessage, type DeliveryOperation } from '@otziv/client-common/delivery-operations';
import { DatePipe, NgTemplateOutlet } from '@angular/common';
import { Component, DestroyRef, ElementRef, Injector, Input, OnInit, afterNextRender, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router } from '@angular/router';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import {
  ManagerApi,
  WorkerRiskIncident,
  WorkerRiskResolutionAction
} from '../../../core/manager.api';
import {
  ManagerControlApi,
  ManagerControlActionType,
  ManagerControlConcreteItem,
  ManagerControlEvent,
  ManagerControlItemDetail,
  ManagerControlItemStatus,
  ManagerControlManagerDetail,
  ManagerControlManager,
  ManagerReportReview,
  ManagerDailySummaryPreview,
  ManagerControlOverdueStatus,
  ManagerControlProblem,
  ManagerControlSection,
  ManagerControlSummary,
  ManagerControlStatus,
  ManagerControlWorkerExplanationStats
} from '../../../core/manager-control.api';
import { apiErrorMessage } from '../../../shared/api-error-message';
import { AdminLayoutComponent } from '../../../shared/admin-layout.component';
import { LoadErrorCardComponent } from '../../../shared/load-error-card.component';
import { ToastService } from '../../../shared/toast.service';
import { copyTextToClipboard } from '../../../shared/clipboard-copy';
import { AuthService } from '../../../core/auth.service';
import { ManagerPerformanceScore } from '../../../core/cabinet.api';
import { managerActionBalanceView } from './manager-action-balance';
import {
  managerControlDetailItemStatusCount,
  managerControlDetailVisibleCount,
  shouldShowManagerControlDetailItem
} from './manager-control-detail-visibility';
import { shouldImmediatelyCloseRiskControlCard } from './manager-control-risk-close';
import { ManagerProblemDiagnosisComponent } from './manager-problem-diagnosis.component';
import { ManagerReviewCommitmentsComponent } from './manager-review-commitments.component';
import { ManagerReviewAnswerAttemptsComponent } from './manager-review-answer-attempts.component';
import { ManagerDeliveryHandoffDialogComponent } from './manager-delivery-handoff-dialog.component';

const ORDER_LIST_STATUSES = new Set([
  'Все',
  'Новый',
  'В проверку',
  'На проверке',
  'Коррекция',
  'Публикация',
  'Опубликовано',
  'Ожидает общего счета',
  'Выставлен счет',
  'Напоминание',
  'Требует внимания',
  'Не оплачено',
  'Бан',
  'Оплачено',
  'Архив'
]);

const TELEGRAM_BINDING_POLL_INTERVAL_MS = 3000;
const TELEGRAM_BINDING_POLL_TIMEOUT_MS = 15 * 60 * 1000;
const REPAIR_RESULT_POLL_INTERVAL_MS = 30_000;
const REPAIR_RESULT_POLL_TIMEOUT_MS = 10 * 60 * 1000;

type RepairResultWatch = {
  managerId: number;
  controlId: number | null | undefined;
  controlDate: string;
  cards: Map<number, { expiresAt: number }>;
};

type ManagerPerformanceFactor = {
  key: string;
  label: string;
  weight: number;
  score: number;
  hint: string;
};

type ManagerPerformanceRow = {
  key: string;
  label: string;
  value: string;
  hint: string;
};

export function isExplicitlyRepairableCommonInvoiceReason(reason: string | null | undefined): boolean {
  const normalized = (reason ?? '').trim().toLowerCase();
  return normalized.includes('нажмите «починить»') || normalized.includes('нажмите "починить"')
    || normalized.includes('нажмите «проверить отправку»');
}

/**
 * Server texts of an autoresponder send whose result is not confirmed. Order cards repeat the task's error message
 * («Исход внешней отправки не определен…», «Подготовленная отправка прервалась…»), automation cards the newer texts.
 */
const UNCERTAIN_AUTORESPONDER_SEND = new RegExp([
  'state_transaction_outcome_uncertain', 'manual_delivery_handoff_pending', '«сверка отправки»',
  'результат предыдущей отправки клиенту не подтвержд', 'whatsapp не подтвердил доставку',
  'исход (?:внешней |автоматической |предыдущей )?отправки (?:этого заказа )?(?:ещё )?(?:не подтвержд|не определ)',
  'результат внешней отправки не определ', 'отправка не была финализирована', 'подготовленная отправка прервалась',
  'отправка осталась без подтверждения'
].join('|'), 'i');

export function isDeliveryReconciliationCard(example: ManagerControlConcreteItem): boolean {
  if (!['ORDER', 'WORKER_ORDER_NEW', 'AUTOMATION_FAILURE', 'COMMON_INVOICE_AUTOMATION', 'COMMON_INVOICE'].includes(example.type)) return false;
  if (example.delivery?.status === 'UNKNOWN' || example.delivery?.errorCode === 'finalization_required') return true;
  const reason = [example.reason, example.clientMessageSendBlockedReason].filter(Boolean).join(' ');
  return /state_transaction_outcome_uncertain|manual_delivery_handoff_pending|message_send_(?:in_progress|stale|unknown)|«проверить отправку»|ручная проверка продолжается|исход (?:автоматической |предыдущей )?отправки (?:этого заказа )?(?:ещё )?не подтвержд|результат предыдущей отправки клиенту не подтвержд|результат отправки сообщения по сч[её]ту не подтвержд/i.test(reason);
}

/** Server markers of an audit card that waits for the owner's check of an answer given outside the chat. */
const CLIENT_CHAT_OWNER_CHECK_STATUS = 'Проверка владельца';
const CLIENT_CHAT_OWNER_CLAIM_PREFIX = 'Менеджер ответил вне чата: «';
const STALE_WHATSAPP_INVITE_MARKER = 'больше не открывает привязанную группу';
const CURRENT_WHATSAPP_INVITE_MARKER = 'Подключённый аккаунт видит актуальную ссылку';

export function shouldHideClientChatUnansweredAfterAction(
  example: Pick<ManagerControlConcreteItem, 'itemStatus'>
): boolean {
  return example.itemStatus === 'RESOLVED';
}

export function isTelegramBindingAutomationIssue(
  example: Pick<ManagerControlConcreteItem, 'type' | 'reason'>
): boolean {
  const reason = (example.reason ?? '').toLowerCase();
  return example.type === 'AUTOMATION_FAILURE'
    && (reason.includes('telegram_group_missing') || reason.includes('для telegram-группы не задан chatid')
      || reason.includes('группа telegram не привязана к компании'));
}

/** MAX: the bot link `https://max.ru/<bot>?start=<payload>` becomes the in-group command `/start <payload>`. */
export function maxGroupLinkCommand(inviteUrl: string): string {
  try {
    const url = new URL(inviteUrl);
    const host = url.hostname.toLowerCase();
    if (host !== 'max.ru' && !host.endsWith('.max.ru')) {
      return '';
    }
    const payload = (url.searchParams.get('start') ?? '').trim();
    if (!payload || !/^[A-Za-z0-9_-]+$/.test(payload)) {
      return '';
    }
    return `/start ${payload}`;
  } catch {
    return '';
  }
}

export function telegramGroupLinkCommand(inviteUrl: string): string {
  try {
    const url = new URL(inviteUrl);
    const host = url.hostname.toLowerCase();
    if (!['t.me', 'telegram.me', 'telegram.dog'].includes(host)) {
      return '';
    }
    const payload = (url.searchParams.get('startgroup') ?? '').trim();
    const botUsername = url.pathname.split('/').filter(Boolean).at(-1) ?? '';
    if (!payload || !/^[A-Za-z0-9_]+$/.test(botUsername)) {
      return '';
    }
    return `/start@${botUsername} ${payload}`;
  } catch {
    return '';
  }
}

export function automationWaitingSlotDate(reason: string | null | undefined): Date | null {
  const match = (reason ?? '').match(
    /(?:следующий слот отправки|система отправит его автоматически):\s*(\d{4})-(\d{2})-(\d{2})[T\s](\d{2}):(\d{2})/i
  );
  if (!match) {
    return null;
  }
  const slot = new Date(
    Number(match[1]),
    Number(match[2]) - 1,
    Number(match[3]),
    Number(match[4]),
    Number(match[5])
  );
  return Number.isNaN(slot.getTime()) ? null : slot;
}

export function isAutomationWaitingForSlotReason(
  reason: string | null | undefined,
  nowMs: number
): boolean {
  const normalized = (reason ?? '').toLowerCase();
  const scheduled = normalized.includes('следующий слот отправки')
    || normalized.includes('очередь автоответчика исправна')
    || (
      normalized.includes('сообщение уже запланировано')
      && normalized.includes('система отправит его автоматически')
    );
  if (!scheduled) {
    return false;
  }
  const slot = automationWaitingSlotDate(reason);
  return slot === null || slot.getTime() > nowMs;
}

export function needsManagerControlDetailSync(
  detail: Pick<ManagerControlManagerDetail, 'dailyControlId' | 'items'>
): boolean {
  return !detail.dailyControlId || detail.items.some((item) =>
    item.itemStatus === 'OPEN'
    && item.group === 'ACTION'
    && (
      item.examples.length !== item.count
      || item.examples.some((example) => !example.controlEntityId)
    )
  );
}

@Component({
  selector: 'app-manager-control',
  imports: [AdminLayoutComponent, DatePipe, FormsModule, LoadErrorCardComponent, NgTemplateOutlet, ManagerProblemDiagnosisComponent, ManagerReviewCommitmentsComponent, ManagerReviewAnswerAttemptsComponent, ManagerDeliveryHandoffDialogComponent],
  templateUrl: './manager-control.component.html',
  styleUrl: './manager-control.component.scss'
})
export class ManagerControlComponent implements OnInit {
  private readonly api = inject(ManagerControlApi);
  private readonly managerApi = inject(ManagerApi);
  private readonly toast = inject(ToastService);
  private readonly auth = inject(AuthService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly destroyRef = inject(DestroyRef);
  private readonly injector = inject(Injector);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly routePersonalControl = this.route.snapshot.data['personalControl'] === true;
  private pendingDetailFocus = false;
  private detailRequestSeq = 0;
  private autoSyncingDetailManagerIds = new Set<number>();
  private telegramBindingPollTimers = new Map<number, number>();
  private repairResultWatch: RepairResultWatch | null = null;
  private repairResultTimer: number | null = null;
  private repairResultRead: Subscription | null = null;

  @Input() embedded = false;
  @Input() personalControl = false;
  @Input() managerPerformance: ManagerPerformanceScore | null = null;

  readonly summary = signal<ManagerControlSummary | null>(null);
  readonly loading = signal(false);
  readonly error = signal<string | null>(null);
  readonly updatingItemIds = signal<Set<number>>(new Set());
  private readonly deliveryTracker = new CardDeliveryTracker();
  readonly deliveries = signal<Record<number, DeliveryOperation>>({});
  readonly concreteRepairResults = signal<Record<number, { message: string; deliveryCheck: boolean }>>({});
  concreteRepairResult(card: ManagerControlConcreteItem): { message: string; deliveryCheck: boolean } | null {
    const result = this.concreteRepairResults()[card.controlEntityId ?? 0];
    const operation = this.deliveries()[card.controlEntityId ?? 0] ?? managerCardDelivery(card);
    if (card.itemStatus === 'RESOLVED' || result?.deliveryCheck && operation?.status === 'SENT' && !operation.errorCode) return null;
    return result ?? null;
  }
  private clearConcreteRepairResult(itemId: number): void {
    this.concreteRepairResults.update(results => {
      const next = { ...results };
      delete next[itemId];
      return next;
    });
  }
  deliveryMessage(card: ManagerControlConcreteItem): string | null {
    return this.clientMessageSendBlockedReason(card)
      || deliveryOperationMessage(this.deliveries()[card.controlEntityId ?? 0] ?? managerCardDelivery(card));
  }
  deliveryBlocked(card: ManagerControlConcreteItem): boolean {
    if (this.clientMessageSendBlockedReason(card)) return true;
    const operation = this.deliveries()[card.controlEntityId ?? 0] ?? managerCardDelivery(card);
    return !!operation && (operation.status !== 'FAILED' || !!operation.errorCode && ['context_changed', 'finalization_required'].includes(operation.errorCode));
  }
  private clientMessageSendBlockedReason(card: ManagerControlConcreteItem): string | null {
    return (card.type === 'ORDER' || card.type === 'WORKER_ORDER_NEW')
      ? card.clientMessageSendBlockedReason?.trim() || null : null;
  }
  private observeDelivery(card: ManagerControlConcreteItem): void {
    const id = card.controlEntityId, operation = managerCardDelivery(card);
    const managerId = this.detail()?.managerId;
    if (!id) return;
    // A fresh card response replaces the previous cycle, including its receipt reader.
    this.deliveryTracker.cancel(id);
    this.deliveries.update(values => {
      const next = { ...values };
      delete next[id];
      return next;
    });
    if (!operation) return;
    // A repair watch reads the whole card, including scheduled/invoice recovery without a manual receipt DTO.
    if (this.repairResultWatch?.cards.has(id)) {
      this.deliveries.update(values => ({ ...values, [id]: operation }));
      return;
    }
    this.deliveryTracker.track(id, operation, () => firstValueFrom(this.api.deliveryOperation(id, operation.operationId)),
      value => {
        const previous = this.deliveries()[id];
        this.deliveries.update(values => ({ ...values, [id]: value }));
        if (previous && previous.status !== 'SENT' && value.status === 'SENT' && !value.errorCode && managerId) {
          this.loadDetails(managerId);
          this.load({ silent: true });
        }
      }, () => !this.destroyRef.destroyed && this.detail()?.managerId === managerId);
  }
  readonly detail = signal<ManagerControlManagerDetail | null>(null);
  readonly detailLoading = signal(false);
  readonly detailError = signal<string | null>(null);
  readonly detailComments = signal<Record<number, string>>({});
  readonly detailConcreteComments = signal<Record<number, string>>({});
  readonly unansweredReplyDrafts = signal<Record<number, string>>({});
  readonly updatingConcreteItemIds = signal<Set<number>>(new Set());
  readonly preparedContactItemIds = signal<Set<number>>(new Set());
  readonly updatingControl = signal(false);
  readonly selectedManagerId = signal<number | null>(null);
  readonly detailPageManagerId = signal<number | null>(null);
  readonly activePerformanceTip = signal<string | null>(null);
  readonly dailySummaryPreview = signal<ManagerDailySummaryPreview | null>(null);
  readonly dailySummaryPreviewLoading = signal(false);
  readonly dailySummaryTelegramSending = signal(false);
  readonly reportReviewTestStarting = signal(false);
  readonly managerReportReviews = signal<ManagerReportReview[]>([]);
  readonly managerReportReviewsLoading = signal(false);
  /** Selected audit report date; null shows the latest date that has audit reports. */
  readonly reportReviewDate = signal<string | null>(null);
  readonly reportReviewLatestDate = signal<string | null>(null);
  readonly reportDisputeComments = signal<Record<number, string>>({});
  readonly resolvingReportReviewIds = signal<Set<number>>(new Set());
  readonly chatLinkEditor = signal<ManagerControlConcreteItem | null>(null);
  readonly chatLinkDraft = signal('');
  readonly chatLinkSaving = signal(false);
  readonly deliveryHandoffItem = signal<ManagerControlConcreteItem | null>(null);
  readonly isDetailPage = computed(() => this.detailPageManagerId() !== null);
  readonly clock = signal(Date.now());
  readonly managers = computed(() => {
    return this.summary()?.managers ?? [];
  });
  readonly topManagers = computed(() => this.managers().slice(0, 6));
  readonly selectedManager = computed(() => {
    const managers = this.managers();
    if (managers.length === 0) {
      return null;
    }
    const selectedId = this.selectedManagerId();
    return managers.find((manager) => manager.managerId === selectedId) ?? managers[0];
  });
  readonly visibleDetailItems = computed(() => {
    return (this.detail()?.items ?? []).filter((item) => this.shouldShowDetailItem(item));
  });
  readonly visibleDetailOpenCount = computed(() => {
    return this.visibleDetailItems().reduce(
      (total, item) => total + this.detailConcreteStatusCount(item, true),
      0
    );
  });
  readonly visibleDetailHandledCount = computed(() => {
    return this.visibleDetailItems().reduce(
      (total, item) => total + this.detailConcreteStatusCount(item, false),
      0
    );
  });

  constructor() {
    // SLA timers show whole minutes. A per-second tick re-rendered the whole
    // control template every second; 30 s keeps the minutes current (as in mobile).
    const clockTimer = window.setInterval(() => this.clock.set(Date.now()), 30_000);
    this.destroyRef.onDestroy(() => {
      window.clearInterval(clockTimer);
      this.stopRepairResultWatch();
      this.deliveryTracker.cancelAll();
      for (const timer of this.telegramBindingPollTimers.values()) {
        window.clearTimeout(timer);
      }
    });
    this.route.paramMap.pipe(takeUntilDestroyed()).subscribe((params) => {
      const rawManagerId = params.get('managerId');
      const managerId = rawManagerId ? Number(rawManagerId) : null;
      if (managerId && Number.isFinite(managerId)) {
        this.pendingDetailFocus = this.route.snapshot.fragment === 'manager-control-problem-COMMON_INVOICES';
        this.detailPageManagerId.set(managerId);
        this.selectedManagerId.set(managerId);
        this.loadDetails(managerId);
        return;
      }
      this.detailPageManagerId.set(null);
      this.clearDetails();
    });
  }

  ngOnInit(): void {
    if (this.isDetailPage()) {
      this.load();
      return;
    }
    this.load();
  }

  repairCompanyChatBinding(example: ManagerControlConcreteItem): void {
    this.repairConcreteItem(example);
  }

  companyBindingActionLabel(example: ManagerControlConcreteItem): string {
    const url = (example.chatUrl || '').toLowerCase();
    if (url.includes('t.me/') || url.includes('telegram.me/') || url.startsWith('tg://')) return 'Привязать Telegram';
    if (url.includes('max.ru/') || url.includes('max.com/')) return 'Привязать MAX';
    if (url.includes('chat.whatsapp.com/')) return 'Починить WhatsApp';
    return 'Починить';
  }

  openControlChatLinkEditor(example: ManagerControlConcreteItem): void {
    this.chatLinkDraft.set(example.chatUrl || '');
    this.chatLinkEditor.set(example);
  }

  closeControlChatLinkEditor(): void {
    if (this.chatLinkSaving()) return;
    this.chatLinkEditor.set(null);
    this.chatLinkDraft.set('');
  }

  saveControlChatLink(): void {
    const example = this.chatLinkEditor();
    if (!example?.entityId || this.chatLinkSaving()) return;
    this.chatLinkSaving.set(true);
    this.managerApi.updateCompanyChatLink(example.entityId, this.chatLinkDraft().trim()).subscribe({
      next: (response) => {
        this.chatLinkSaving.set(false);
        this.chatLinkEditor.set(null);
        this.chatLinkDraft.set('');
        response.repaired
          ? this.toast.success('Ссылка сохранена', 'Группа привязана')
          : this.toast.warning('Ссылка сохранена', response.message || 'Нажмите «Починить» для завершения привязки');
        this.reloadSelectedManagerDetail();
      },
      error: (error) => {
        this.chatLinkSaving.set(false);
        this.toast.error('Ссылка не сохранена', apiErrorMessage(error, 'Не удалось обновить ссылку на чат'));
      }
    });
  }

  private reloadSelectedManagerDetail(): void {
    const managerId = this.detail()?.managerId ?? this.selectedManagerId();
    if (managerId) this.loadDetails(managerId);
  }

  load(options: { silent?: boolean; sync?: boolean } = {}): void {
    if (!options.silent) {
      this.loading.set(true);
      this.error.set(null);
    }
    const request = options.sync ? this.api.syncToday() : this.api.today();
    request.subscribe({
      next: (summary) => {
        this.summary.set(summary);
        if (this.canManageDailySummary()) {
          this.loadManagerReportReviews();
        }
        const selectedId = this.detailPageManagerId() ?? this.selectedManagerId();
        if (this.isPersonalControl()) {
          const personalManagerId = summary.managers[0]?.managerId ?? null;
          this.selectedManagerId.set(personalManagerId);
          if (!personalManagerId) {
            this.clearDetails();
          }
        } else if (this.detailPageManagerId()) {
          this.selectedManagerId.set(this.detailPageManagerId());
        } else if (!selectedId || !summary.managers.some((manager) => manager.managerId === selectedId)) {
          this.selectedManagerId.set(summary.managers[0]?.managerId ?? null);
        }
        if (!options.silent) {
          this.loading.set(false);
        }
      },
      error: (err) => {
        const message = apiErrorMessage(err, 'Контроль менеджеров не загрузился');
        if (!options.silent) {
          this.error.set(message);
          this.loading.set(false);
          this.toast.error('Контроль не загружен', message);
        }
      }
    });
  }

  refreshControl(): void {
    const detailManagerId = this.detailPageManagerId() ?? (this.isPersonalControl() ? this.selectedManagerId() : null);
    if (detailManagerId) {
      this.syncDetails(detailManagerId);
      return;
    }
    this.load({ sync: true });
  }

  canManageDailySummary(): boolean {
    return this.auth.hasAnyRealmRole(['ADMIN', 'OWNER']);
  }

  buildDailySummaryPreview(): void {
    if (this.dailySummaryPreviewLoading()) return;
    this.dailySummaryPreviewLoading.set(true);
    this.api.calculateDailySummary(this.summaryDate() || undefined).subscribe({
      next: () => {
        this.api.dailySummaryPreview(this.summaryDate() || undefined).subscribe({
          next: (preview) => {
            this.dailySummaryPreview.set(preview);
            this.dailySummaryPreviewLoading.set(false);
          },
          error: (err) => {
            this.dailySummaryPreviewLoading.set(false);
            this.toast.error('Предпросмотр не сформирован', apiErrorMessage(err, 'Не удалось загрузить текст сводки'));
          }
        });
      },
      error: (err) => {
        this.dailySummaryPreviewLoading.set(false);
        this.toast.error('Сводка не рассчитана', apiErrorMessage(err, 'Не удалось рассчитать дневные показатели'));
      }
    });
  }

  closeDailySummaryPreview(): void {
    this.dailySummaryPreview.set(null);
  }

  sendDailySummaryToTelegram(): void {
    if (this.dailySummaryTelegramSending()) return;
    this.dailySummaryTelegramSending.set(true);
    this.api.sendDailySummaryToTelegram(this.summaryDate() || undefined).subscribe({
      next: (result) => {
        this.dailySummaryTelegramSending.set(false);
        this.toast.success(
          'Аудит отправлен в Telegram',
          `${result.managerCount} менеджеров · сообщений: ${result.messageCount}`
        );
      },
      error: (err) => {
        this.dailySummaryTelegramSending.set(false);
        this.toast.error(
          'Аудит не отправлен',
          apiErrorMessage(err, 'Не удалось отправить аудит в Telegram')
        );
      }
    });
  }

  startReportReviewTest(): void {
    if (this.reportReviewTestStarting()) return;
    this.reportReviewTestStarting.set(true);
    this.api.startManagerReportReviewTest(this.summaryDate() || undefined).subscribe({
      next: (result) => {
        this.reportReviewTestStarting.set(false);
        this.toast.success(
          'Тестовый аудит отправлен',
          `${result.sourceManagerName} · вопросов: ${result.issueCount}. Откройте личный Telegram.`
        );
        this.loadManagerReportReviews();
      },
      error: (err) => {
        this.reportReviewTestStarting.set(false);
        this.toast.error(
          'Тестовый аудит не запущен',
          apiErrorMessage(err, 'Не удалось создать тестовую попытку')
        );
      }
    });
  }

  loadManagerReportReviews(): void {
    if (this.managerReportReviewsLoading()) return;
    this.managerReportReviewsLoading.set(true);
    const selectedDate = this.reportReviewDate();
    this.api.managerReportReviews(selectedDate ?? undefined).subscribe({
      next: (reviews) => {
        this.managerReportReviews.set(reviews);
        if (!selectedDate) {
          const latest = reviews[0]?.summaryDate?.slice(0, 10) ?? null;
          if (latest) this.reportReviewLatestDate.set(latest);
        }
        this.managerReportReviewsLoading.set(false);
      },
      error: () => {
        this.managerReportReviews.set([]);
        this.managerReportReviewsLoading.set(false);
      }
    });
  }

  /** Audit remarks of an earlier report date; null returns to the latest date. */
  selectReportReviewDate(date: string | null): void {
    const value = date && /^\d{4}-\d{2}-\d{2}$/.test(date) ? date : null;
    const latest = this.reportReviewLatestDate();
    this.reportReviewDate.set(value && latest && value >= latest ? null : value);
    this.loadManagerReportReviews();
  }

  shiftReportReviewDate(days: number): void {
    const current = this.reportReviewDate() ?? this.reportReviewLatestDate();
    if (!current) return;
    this.selectReportReviewDate(this.shiftIsoDate(current, days));
  }

  canShowLaterReportReviews(): boolean {
    return this.reportReviewDate() !== null;
  }

  /** The latest report date and the six days before it. */
  reportReviewRecentDates(): string[] {
    const latest = this.reportReviewLatestDate();
    if (!latest) return [];
    return Array.from({ length: 7 }, (_, index) => this.shiftIsoDate(latest, -index));
  }

  isSelectedReportReviewDate(date: string): boolean {
    return (this.reportReviewDate() ?? this.reportReviewLatestDate()) === date;
  }

  private shiftIsoDate(date: string, days: number): string {
    const [year, month, day] = date.split('-').map(Number);
    const shifted = new Date(Date.UTC(year, month - 1, day + days));
    return shifted.toISOString().slice(0, 10);
  }

  reportReviewStatus(review: ManagerReportReview): string {
    if (review.restrictedAt && !review.restrictionReleasedAt && !review.aiVerificationPaused) {
      return 'доступ ограничен · ждём завершения разбора';
    }
    if (review.openDisputeCount > 0 && review.status !== 'DISPUTED') {
      return `идёт проверка · спорных пунктов ${review.openDisputeCount}`;
    }
    switch (review.status) {
      case 'DELIVERED':
        return 'доставлен, не открыт';
      case 'READING':
        return 'изучает отчёт';
      case 'QUESTION_PENDING':
        return 'отвечает на вопросы';
      case 'PLAN_PENDING':
        return 'ждём план';
      case 'COMPLETED':
        if (review.answerQuality === 'AUDIT_RESET') return 'закрыт при запуске обновлённого аудита';
        if (review.answerQuality === 'AUDIT_DISABLED') return 'закрыт: аудит отключён';
        if (review.answerQuality === 'REPORT_WITHDRAWN') return 'проверка закрыта · замечания сняты';
        if (review.autoCompleted) return 'принят автоматически · обязательных вопросов нет';
        return 'отчёт принят';
      case 'DISPUTE_PENDING':
        return 'формулирует спор';
      case 'DISPUTED':
        return 'оспорен · нужен аудит';
      default:
        return review.status;
    }
  }

  reportReviewTone(review: ManagerReportReview): string {
    if ((review.restrictedAt && !review.restrictionReleasedAt && !review.aiVerificationPaused)
      || review.status === 'DISPUTED'
      || review.auditRequired) return 'red';
    if (review.status === 'COMPLETED') return 'green';
    return 'yellow';
  }

  reportReviewProgress(review: ManagerReportReview): string {
    const validIssues = review.issues?.filter((issue) => issue.status !== 'WITHDRAWN') ?? [];
    const answeredIssues = validIssues.filter((issue) => issue.status === 'ANSWERED').length;
    const withdrawnIssues = review.issues?.filter((issue) => issue.status === 'WITHDRAWN').length ?? 0;
    const questions = validIssues.length > 0
      ? `${answeredIssues}/${validIssues.length} действующих вопросов`
      : withdrawnIssues > 0
        ? 'действующих вопросов нет'
      : review.questionCount > 0
        ? `${review.acceptedAnswerCount}/${review.questionCount} ответов`
      : 'вопросы ещё не начаты';
    const withdrawn = withdrawnIssues > 0 ? ` · снято ${withdrawnIssues}` : '';
    const time = review.totalReviewSeconds > 0
      ? ` · проверка ${this.reportReviewDuration(review.totalReviewSeconds)}`
      : '';
    return `${questions}${withdrawn}${time}`;
  }

  reportReviewDuration(seconds: number): string {
    if (seconds < 60) return `${Math.max(0, seconds)} сек`;
    const minutes = Math.floor(seconds / 60);
    const rest = seconds % 60;
    return rest > 0 ? `${minutes} мин ${rest} сек` : `${minutes} мин`;
  }

  reportReviewEventLabel(eventType: string): string {
    switch (eventType) {
      case 'DELIVERED': return 'Отчёт доставлен';
      case 'STARTED': return 'Разбор начат';
      case 'READING_STARTED': return 'Отчёт открыт для изучения';
      case 'READING_CONFIRMED': return 'Прочтение подтверждено';
      case 'DEADLINE_STARTED': return 'Начат срок прохождения';
      case 'ANSWER_ACCEPTED': return 'Ответ принят';
      case 'ANSWER_REJECTED': return 'Запрошено уточнение';
      case 'ANSWER_EVIDENCE_SNAPSHOT': return 'Данные, использованные при проверке ответа';
      case 'ANSWER_SHADOW_ASSESSED': return 'Результат проверки в режиме наблюдения';
      case 'PLAN_SHADOW_ASSESSED': return 'Проверка плана в режиме наблюдения';
      case 'ANSWER_CHECK_DEFERRED': return 'Ответ сохранён, проверка ожидается';
      case 'PLAN_ACCEPTED': return 'План принят';
      case 'PLAN_REJECTED': return 'План отправлен на уточнение';
      case 'DISPUTE_REQUESTED': return 'Запрошено описание спора';
      case 'DISPUTED': return 'Отчёт оспорен';
      case 'RESTRICTION_APPLIED': return 'Рабочие разделы ограничены';
      case 'RESTRICTION_RELEASED': return 'Доступ восстановлен';
      case 'DISPUTE_ACCEPTED': return 'Неточность отчёта подтверждена';
      case 'DISPUTE_REJECTED': return 'Исходный отчёт подтверждён';
      case 'ISSUE_DISPUTE_ACCEPTED': return 'Оспоренное замечание снято';
      case 'ISSUE_DISPUTE_REJECTED': return 'Оспоренное замечание подтверждено';
      case 'ISSUE_DISPUTE_CONTEXT_REQUESTED': return 'По замечанию запрошен контекст';
      case 'REVIEW_CANCELLED_NO_VALID_ISSUES': return 'Аудит отменён: корректных замечаний не осталось';
      case 'AUTO_COMPLETED': return 'Принят автоматически: обязательных вопросов по доступным данным нет';
      case 'REVIEW_COMPLETED': return 'Все вопросы пройдены';
      case 'AUDIT_RESET': return 'Разбор закрыт при запуске обновлённого аудита';
      case 'AUDIT_DISABLED': return 'Аудит отключён в настройках';
      case 'DEADLINE_RESTARTED_AFTER_OWNER_DECISION': return 'Срок начат заново после решения владельца';
      case 'AI_VERIFICATION_PAUSED': return 'Проверка приостановлена: ИИ недоступен';
      case 'AI_VERIFICATION_RESUMED': return 'Проверка возобновлена';
      case 'OWNER_VERIFICATION_REQUESTED': return 'Проверка передана владельцу';
      case 'COMMUNICATION_EVIDENCE_REFRESHED': return 'Найдены данные для повторной проверки сохранённого ответа';
      case 'ANSWER_ASSESSMENT_VERSION': return 'Сохранена версия оценки ответа';
      case 'ANSWER_EVIDENCE_SUPPLEMENT': return 'Сохранены дополнительные исторические факты';
      case 'SYSTEM_SOURCE_QUESTION_WITHDRAWN': return 'Вопрос снят после сверки источника';
      default: return eventType;
    }
  }

  reportReviewIssueStatus(status: string): string {
    switch (status) {
      case 'PENDING': return 'ожидает ответа';
      case 'ANSWERED': return 'ответ принят';
      case 'DISPUTE_PENDING': return 'ожидается описание спора';
      case 'DISPUTED': return 'оспорено';
      case 'WITHDRAWN': return 'снято после проверки';
      case 'NEEDS_CONTEXT': return 'нужна дополнительная проверка';
      default: return status;
    }
  }

  setReportDisputeComment(reviewId: number, value: string): void {
    this.reportDisputeComments.update((comments) => ({ ...comments, [reviewId]: value }));
  }

  isResolvingReportReview(reviewId: number): boolean {
    return this.resolvingReportReviewIds().has(reviewId);
  }

  resolveReportDispute(
    review: ManagerReportReview,
    action: 'REPORT_INCORRECT' | 'REPORT_CONFIRMED' | 'REPORT_NEEDS_CONTEXT'
  ): void {
    if (this.isResolvingReportReview(review.reviewId)) return;
    const comment = (this.reportDisputeComments()[review.reviewId] ?? '').trim();
    this.resolvingReportReviewIds.update((ids) => new Set(ids).add(review.reviewId));
    this.api.resolveManagerReportDispute(review.reviewId, { action, comment }).subscribe({
      next: () => {
        this.resolvingReportReviewIds.update((ids) => {
          const next = new Set(ids);
          next.delete(review.reviewId);
          return next;
        });
        const title = action === 'REPORT_INCORRECT'
          ? 'Неточность подтверждена'
          : action === 'REPORT_CONFIRMED'
            ? 'Отчёт подтверждён'
            : 'Запрошен дополнительный контекст';
        const message = action === 'REPORT_INCORRECT'
          ? 'Снято только выбранное замечание. Остальные вопросы аудита сохранены.'
          : action === 'REPORT_CONFIRMED'
            ? 'Выбранное замечание возвращено в очередь вопросов.'
            : 'Выбранный пункт приостановлен до проверки дополнительного контекста.';
        this.toast.success(title, message);
        this.loadManagerReportReviews();
      },
      error: (err) => {
        this.resolvingReportReviewIds.update((ids) => {
          const next = new Set(ids);
          next.delete(review.reviewId);
          return next;
        });
        this.toast.error('Решение не сохранено', apiErrorMessage(err, 'Не удалось обработать спор'));
      }
    });
  }

  statusLabel(status: ManagerControlStatus): string {
    switch (status) {
      case 'RED':
        return 'Красный';
      case 'YELLOW':
        return 'Желтый';
      default:
        return 'Зеленый';
    }
  }

  statusIcon(status: ManagerControlStatus): string {
    switch (status) {
      case 'RED':
        return 'error';
      case 'YELLOW':
        return 'report_problem';
      default:
        return 'task_alt';
    }
  }

  generatedAt(): string {
    return this.summary()?.generatedAt ?? '';
  }

  summaryDate(): string {
    return this.summary()?.date ?? '';
  }

  redCount(): number {
    return this.summary()?.redCount ?? 0;
  }

  yellowCount(): number {
    return this.summary()?.yellowCount ?? 0;
  }

  greenCount(): number {
    return this.summary()?.greenCount ?? 0;
  }

  attentionTotal(): number {
    return this.managers().reduce((sum, manager) => sum + this.currentActionCount(manager), 0);
  }

  criticalTotal(): number {
    return this.managers().reduce((sum, manager) => sum + this.currentCriticalActionCount(manager), 0);
  }

  otherCriticalCount(manager: ManagerControlManager): number {
    const balance = managerActionBalanceView(manager);
    return balance.unanswered + balance.other;
  }

  currentActionCount(manager: ManagerControlManager): number {
    return managerActionBalanceView(manager).remaining;
  }

  currentCriticalActionCount(manager: ManagerControlManager): number {
    const balance = managerActionBalanceView(manager);
    return balance.overdue + balance.risks + balance.unanswered + balance.other;
  }

  currentOverdueCount(manager: ManagerControlManager): number {
    return managerActionBalanceView(manager).overdue;
  }

  currentRiskCount(manager: ManagerControlManager): number {
    return managerActionBalanceView(manager).risks;
  }

  dailyTaskTotal(manager: ManagerControlManager): number {
    return managerActionBalanceView(manager).total;
  }

  dailyTaskProgress(manager: ManagerControlManager): number {
    const total = this.dailyTaskTotal(manager);
    if (total === 0) {
      return 100;
    }
    return Math.max(0, Math.min(100, Math.round(this.dailyTaskCompleted(manager) * 100 / total)));
  }

  dailyTaskCompleted(manager: ManagerControlManager): number {
    return managerActionBalanceView(manager).completed;
  }

  dailyTaskProgressExplanation(manager: ManagerControlManager): string {
    const balance = managerActionBalanceView(manager);
    return `Всего к обработке: ${balance.total}. Обработано менеджером: ${balance.handled}. Снято автоматически: ${balance.autoClosed}. Остаётся к действию: ${balance.remaining}.`;
  }

  dailyTaskBalance(manager: ManagerControlManager): string {
    const balance = managerActionBalanceView(manager);
    return `Баланс: ${balance.total} = ${balance.handled} обработано + ${balance.autoClosed} автоматически + ${balance.remaining} осталось`;
  }

  dailyTaskHandledBreakdown(manager: ManagerControlManager): string {
    const balance = managerActionBalanceView(manager);
    return `Обработано: решено ${balance.resolved} · действие выполнено ${balance.actionTaken} · отложено ${balance.deferred} · принято ${balance.acknowledged}`;
  }

  dailyTaskRemainingBreakdown(manager: ManagerControlManager): string {
    const balance = managerActionBalanceView(manager);
    return `Осталось: просрочки ${balance.overdue} · риски ${balance.risks} · без ответа ${balance.unanswered} · прочее ${balance.other}`;
  }

  queueDuration(seconds: number): string {
    const hours = Math.floor(Math.max(0, seconds) / 3600);
    const minutes = Math.floor((Math.max(0, seconds) % 3600) / 60);
    return `${hours} ч ${minutes} мин`;
  }

  slaTimer(item: ManagerControlProblem | ManagerControlConcreteItem | ManagerControlSection): string {
    this.clock();
    if (item.itemStatus && item.itemStatus !== 'OPEN') {
      return '';
    }
    const startedAt = this.slaStartedAt(item);
    if (startedAt === null) return '';
    return `Без решения: ${this.elapsedShort(Date.now() - startedAt)}`;
  }

  slaTimerClass(item: ManagerControlProblem | ManagerControlConcreteItem | ManagerControlSection): string {
    this.clock();
    if (item.itemStatus && item.itemStatus !== 'OPEN') {
      return '';
    }
    const now = Date.now();
    const target = this.dateTimeMs(item.targetDeadlineAt);
    const hard = this.dateTimeMs(item.hardDeadlineAt) ?? target;
    if (target === null && hard === null) return '';
    if (hard !== null && now > hard) return 'sla-overdue';
    if (target !== null && now > target) return 'sla-late';
    return 'sla-target';
  }

  slaCardClass(item: ManagerControlProblem | ManagerControlConcreteItem | ManagerControlSection): string {
    const timerClass = this.slaTimerClass(item);
    return timerClass ? `sla-card-${timerClass.replace('sla-', '')}` : '';
  }

  private slaStartedAt(item: ManagerControlProblem | ManagerControlConcreteItem | ManagerControlSection): number | null {
    const direct = this.dateTimeMs(item.firstObservedAt);
    if (direct !== null) return direct;
    const target = this.dateTimeMs(item.targetDeadlineAt);
    if (target !== null) return target - 30 * 60_000;
    const hard = this.dateTimeMs(item.hardDeadlineAt);
    if (hard !== null) return hard - 60 * 60_000;
    return null;
  }

  private dateTimeMs(value: string | null | undefined): number | null {
    if (!value) return null;
    const time = new Date(value).getTime();
    return Number.isFinite(time) ? time : null;
  }

  private elapsedShort(milliseconds: number): string {
    const minutes = Math.max(0, Math.floor(milliseconds / 60_000));
    if (minutes < 1) return 'меньше 1 мин';
    return this.durationShort(minutes * 60_000);
  }

  private durationShort(milliseconds: number): string {
    const minutes = Math.max(0, Math.ceil(milliseconds / 60_000));
    if (minutes < 60) return `${minutes} мин`;
    const hours = Math.floor(minutes / 60);
    const rest = minutes % 60;
    return rest > 0 ? `${hours} ч ${rest} мин` : `${hours} ч`;
  }

  countToneClass(count: number | null | undefined): string {
    const value = count ?? 0;
    if (value <= 0) {
      return 'tone-green';
    }
    if (value <= 5) {
      return 'tone-blue';
    }
    if (value <= 10) {
      return 'tone-yellow';
    }
    if (value < 20) {
      return 'tone-orange';
    }
    return 'tone-red';
  }

  detailCountToneClass(count: number | null | undefined): string {
    const value = count ?? 0;
    if (value <= 3) {
      return 'detail-tone-green';
    }
    if (value <= 5) {
      return 'detail-tone-blue';
    }
    if (value <= 10) {
      return 'detail-tone-yellow';
    }
    if (value < 20) {
      return 'detail-tone-orange';
    }
    return 'detail-tone-red';
  }

  workloadTotal(): number {
    return this.summary()?.workloadTotal ?? 0;
  }

  managersTotal(): number {
    return this.summary()?.managersTotal ?? 0;
  }

  actionProblems(manager: ManagerControlManager): ManagerControlProblem[] {
    return manager.problems.filter((problem) =>
      problem.group === 'ACTION' && (!problem.itemStatus || problem.itemStatus === 'OPEN')
    );
  }

  actionProblemTargetUrl(manager: ManagerControlManager, problem: ManagerControlProblem): string {
    if (problem.code !== 'COMMON_INVOICES' || problem.group !== 'ACTION') return problem.targetUrl;
    const anchor = '#manager-control-problem-COMMON_INVOICES';
    return this.isPersonalControl() ? anchor : `/admin/manager-control/${manager.managerId}${anchor}`;
  }

  openActionProblem(event: MouseEvent, manager: ManagerControlManager, problem: ManagerControlProblem): void {
    if (problem.code !== 'COMMON_INVOICES' || problem.group !== 'ACTION'
      || event.button !== 0 || event.ctrlKey || event.metaKey || event.shiftKey || event.altKey) return;
    event.preventDefault();
    this.openDetails(manager, true);
  }

  overdueBreakdown(manager: ManagerControlManager): string {
    return manager.overdueStatuses
      .filter((overdue) => overdue.count > 0)
      .map((overdue) => `${overdue.status} ${overdue.count}`)
      .join(' · ');
  }

  workloadProblems(manager: ManagerControlManager): ManagerControlProblem[] {
    return manager.problems.filter((problem) => problem.group === 'WORKLOAD');
  }

  actionSections(manager: ManagerControlManager): ManagerControlSection[] {
    return manager.workerSections.filter((section) =>
      section.group === 'ACTION'
      && section.count > 0
      && (!section.itemStatus || section.itemStatus === 'OPEN')
    );
  }

  workloadSections(manager: ManagerControlManager): ManagerControlSection[] {
    return manager.workerSections.filter((section) => section.group === 'WORKLOAD' && section.count > 0);
  }

  workerActionCount(manager: ManagerControlManager): number {
    return this.actionSections(manager).reduce((sum, section) => sum + section.count, 0);
  }

  workloadProblemAlert(manager: ManagerControlManager, problem: ManagerControlProblem): string {
    if (problem.code === 'ORDERS_WORKLOAD' && manager.overdueOrderCount > 0) {
      return `${manager.overdueOrderCount} проср.`;
    }
    if (problem.code === 'WORKER_WORKLOAD') {
      const actionCount = this.workerActionCount(manager);
      return actionCount > 0 ? `${actionCount} к действию` : '';
    }
    return '';
  }

  managerPerformanceRows(manager: ManagerControlManager): ManagerPerformanceRow[] {
    const performance = manager.managerPerformance;
    if (!performance) {
      return [];
    }
    return [
      {
        key: 'team-progress',
        label: 'Команда 100%',
        value: performance.teamProgressEligibleDays > 0
          ? `${performance.teamProgressReached100Days}/${performance.teamProgressEligibleDays} дн. · ${this.percent(performance.teamProgressReached100Rate)}`
          : '-',
        hint: `Дни, когда к 23:59 все закреплённые работники закрыли на 100% задачи, поступившие до 23:00. Задачи последнего часа переходят на следующий день. Средний итоговый прогресс: ${this.percent(performance.teamProgressAveragePercent)}; незакрытых сотруднико-дней: ${performance.teamProgressMissedWorkerDays}.`
      },
      {
        key: 'problem-sla-rate',
        label: 'В срок проблем',
        value: this.percent(performance.problemSlaRate),
        hint: 'Доля замечаний, которые уже обработаны или пока идут без нарушения норматива 8 часов. Чем выше процент, тем лучше оценка.'
      },
      {
        key: 'client-sla-rate',
        label: 'В срок клиентов',
        value: this.percent(performance.clientSlaRate),
        hint: 'Доля клиентских сообщений, на которые ответили или пока отвечают без нарушения норматива 30 минут.'
      },
      {
        key: 'overdue-rate',
        label: 'Просрочки',
        value: `${this.percent(performance.overdueRate)} · ${this.decimal(performance.avgDailyOverdue)} в день`,
        hint: 'Процент просроченных заказов и среднее число просрочек в день. Чем меньше и свежее просрочки, тем выше балл.'
      },
      {
        key: 'workload',
        label: 'Заказы / спец.',
        value: `${this.amount(performance.workloadOrder)} / ${this.amount(performance.workloadWorker)}`,
        hint: 'Текущая нагрузка менеджера: рабочие заказы и задачи специалистов. Большая нагрузка учитывается при итоговой оценке.'
      },
      {
        key: 'client-replies',
        label: 'Ответы',
        value: performance.clientReplyMedianMinutes > 0 ? `${this.decimal(performance.clientReplyMedianMinutes)} / ${this.decimal(performance.clientReplyP90Minutes)} мин.` : '-',
        hint: 'Медианное и 90-процентильное время ответа клиентам в минутах. Первое число типичное, второе показывает долгие ответы.'
      },
      {
        key: 'backlog',
        label: 'Хвосты',
        value: this.amount(performance.backlogCount),
        hint: 'Количество открытых или повторяющихся незакрытых проблем. Чем больше хвостов, тем сильнее проседает стабильность.'
      }
    ];
  }

  performanceRowTipKey(manager: ManagerControlManager, row: ManagerPerformanceRow): string {
    return `${manager.managerId}-row-${row.key}`;
  }

  togglePerformanceRowTip(event: MouseEvent, manager: ManagerControlManager, row: ManagerPerformanceRow): void {
    event.stopPropagation();
    const key = this.performanceRowTipKey(manager, row);
    this.activePerformanceTip.set(this.activePerformanceTip() === key ? null : key);
  }

  activePerformanceRowHint(manager: ManagerControlManager): string | null {
    const activeKey = this.activePerformanceTip();
    if (!activeKey) {
      return null;
    }
    return this.managerPerformanceRows(manager)
      .find((row) => this.performanceRowTipKey(manager, row) === activeKey)
      ?.hint ?? null;
  }

  managerPerformanceFactors(manager: ManagerControlManager): ManagerPerformanceFactor[] {
    const performance = manager.managerPerformance;
    if (!performance) {
      return [];
    }
    return [
      {
        key: 'team-completion',
        label: 'Команда 100%',
        weight: 15,
        score: performance.teamCompletionScore,
        hint: 'Итог работы команды к 23:59 по задачам, поступившим до 23:00: 70% фактора — доля дней, когда все работники достигли 100%; 30% — средний итоговый прогресс команды.'
      },
      {
        key: 'problem-speed',
        label: 'Проблемы',
        weight: 17,
        score: performance.problemSpeedScore,
        hint: 'Скорость решения замечаний из дневного контроля. Открытые задачи не штрафуются жестко, пока они еще внутри SLA 8 часов.'
      },
      {
        key: 'client-response',
        label: 'Клиенты',
        weight: 21,
        score: performance.clientResponseScore,
        hint: 'Скорость ответа клиентам. Открытые сообщения считаются по текущему времени и штрафуются только по мере приближения или выхода за норматив 30 минут.'
      },
      {
        key: 'overdue-control',
        label: 'Просрочки',
        weight: 21,
        score: performance.overdueControlScore,
        hint: 'Доля просроченных заказов в рабочей базе и возраст просрочек. Меньше и моложе просрочки дают выше балл.'
      },
      {
        key: 'specialist-risk',
        label: 'Спец. и риски',
        weight: 13,
        score: performance.specialistRiskScore,
        hint: `Проблемы специалистов считаются по SLA 8 часов, риски по SLA 2 часа. Качество обработки рисков: ${performance.riskQualityScore}/100.`
      },
      {
        key: 'control-discipline',
        label: 'Контроль',
        weight: 9,
        score: performance.controlDisciplineScore,
        hint: 'Принятие контроля, закрытие дня и отсутствие формального быстрого прокликивания.'
      },
      {
        key: 'stability',
        label: 'Стабильность',
        weight: 4,
        score: performance.stabilityScore,
        hint: 'Меньше повторных проблем и отложенных задач означает более высокий балл.'
      }
    ];
  }

  performanceTipKey(manager: ManagerControlManager, factor: ManagerPerformanceFactor): string {
    return `${manager.managerId}-${factor.key}`;
  }

  togglePerformanceTip(event: MouseEvent, manager: ManagerControlManager, factor: ManagerPerformanceFactor): void {
    event.stopPropagation();
    const key = this.performanceTipKey(manager, factor);
    this.activePerformanceTip.set(this.activePerformanceTip() === key ? null : key);
  }

  performanceToneClass(score: number | null | undefined): string {
    const value = score ?? 0;
    if (value >= 90) {
      return 'excellent';
    }
    if (value >= 80) {
      return 'good';
    }
    if (value >= 40) {
      return 'warning';
    }
    return 'risk';
  }

  workloadLevelLabel(value: string | null | undefined): string {
    switch (value) {
      case 'EXTREME':
        return 'очень высокая';
      case 'HIGH':
        return 'высокая';
      case 'NORMAL':
        return 'нормальная';
      default:
        return 'низкая';
    }
  }

  hasActionRows(manager: ManagerControlManager): boolean {
    return this.actionProblems(manager).length > 0
      || manager.overdueStatuses.some((item) => !item.itemStatus || item.itemStatus === 'OPEN')
      || this.actionSections(manager).length > 0;
  }

  hasWorkloadRows(manager: ManagerControlManager): boolean {
    return this.workloadProblems(manager).length > 0 || this.workloadSections(manager).length > 0;
  }

  workerExplanationRows(manager: ManagerControlManager): ManagerControlWorkerExplanationStats[] {
    return manager.workerExplanationStats ?? [];
  }

  hasWorkerExplanationRows(manager: ManagerControlManager): boolean {
    return this.workerExplanationRows(manager).length > 0;
  }

  workerExplanationTone(row: ManagerControlWorkerExplanationStats): string {
    if (row.overdueCount > 0) {
      return 'red';
    }
    if (row.unansweredCount > 0) {
      return 'yellow';
    }
    return 'green';
  }

  workerAverageResponseLabel(row: ManagerControlWorkerExplanationStats): string {
    return row.averageResponseMinutes > 0 ? `${this.decimal(row.averageResponseMinutes)} мин.` : '-';
  }

  workerExplanationSummary(row: ManagerControlWorkerExplanationStats): string {
    return `${row.requestCount} запросов · ${row.unansweredCount} без ответа · ${row.overdueCount} проср. · ср. ${this.workerAverageResponseLabel(row)}`;
  }

  shouldShowDetailItem(item: ManagerControlItemDetail): boolean {
    return shouldShowManagerControlDetailItem(item);
  }

  detailItemVisibleCount(item: ManagerControlItemDetail): number {
    return managerControlDetailVisibleCount(item);
  }

  private detailConcreteStatusCount(item: ManagerControlItemDetail, open: boolean): number {
    return managerControlDetailItemStatusCount(item, open);
  }

  selectManager(manager: ManagerControlManager): void {
    if (this.selectedManagerId() !== manager.managerId) {
      this.activePerformanceTip.set(null);
    }
    this.selectedManagerId.set(manager.managerId);
  }

  openDetails(manager: ManagerControlManager, focusCommonInvoices = false): void {
    this.selectManager(manager);
    this.pendingDetailFocus = focusCommonInvoices;
    if (this.isPersonalControl()) {
      this.detailPageManagerId.set(manager.managerId);
      this.loadDetails(manager.managerId);
      return;
    }
    void this.router.navigate(['/admin/manager-control', manager.managerId], focusCommonInvoices
      ? { fragment: 'manager-control-problem-COMMON_INVOICES' } : undefined);
  }

  private loadDetails(managerId: number): void {
    this.stopRepairResultWatch();
    const requestId = ++this.detailRequestSeq;
    this.detail.set(null);
    this.detailError.set(null);
    this.detailLoading.set(true);
    this.preparedContactItemIds.set(new Set());
    this.api.managerDetails(managerId).subscribe({
      next: (detail) => {
        if (requestId !== this.detailRequestSeq || detail.managerId !== managerId) {
          return;
        }
        this.applyDetail(detail);
        if (this.autoSyncUnsyncedDetails(detail)) {
          return;
        }
        this.detailLoading.set(false);
      },
      error: (err) => {
        if (requestId !== this.detailRequestSeq) {
          return;
        }
        const message = apiErrorMessage(err, 'Детализация менеджера не загрузилась');
        this.detailError.set(message);
        this.detailLoading.set(false);
        this.toast.error('Детализация не загружена', message);
      }
    });
  }

  private syncDetails(managerId: number, closedChatItems?: number): void {
    this.stopRepairResultWatch();
    const requestId = ++this.detailRequestSeq;
    this.detailError.set(null);
    this.detailLoading.set(true);
    this.preparedContactItemIds.set(new Set());
    this.api.syncManagerDetails(managerId).subscribe({
      next: (detail) => {
        if (requestId !== this.detailRequestSeq || detail.managerId !== managerId) {
          return;
        }
        this.applyDetail(detail);
        this.detailLoading.set(false);
        if (closedChatItems === undefined) {
          this.toast.success('Контроль обновлен', 'Карточки синхронизированы');
        } else if (closedChatItems > 0) {
          this.toast.success('Чаты проверены', `Закрыто карточек: ${closedChatItems}`);
        } else {
          this.toast.info('Чаты проверены', 'Новых оснований для закрытия нет');
        }
        this.load({ silent: true });
      },
      error: (err) => {
        if (requestId !== this.detailRequestSeq) {
          return;
        }
        const message = apiErrorMessage(err, 'Контроль не синхронизирован');
        this.detailError.set(message);
        this.detailLoading.set(false);
        this.toast.error('Контроль не обновлен', message);
      }
    });
  }

  private autoSyncUnsyncedDetails(detail: ManagerControlManagerDetail): boolean {
    if (!needsManagerControlDetailSync(detail) || this.autoSyncingDetailManagerIds.has(detail.managerId)) {
      return false;
    }
    this.autoSyncingDetailManagerIds.add(detail.managerId);
    const requestId = ++this.detailRequestSeq;
    this.detailError.set(null);
    this.detailLoading.set(true);
    this.api.syncManagerDetails(detail.managerId).subscribe({
      next: (syncedDetail) => {
        this.autoSyncingDetailManagerIds.delete(detail.managerId);
        if (requestId !== this.detailRequestSeq || syncedDetail.managerId !== detail.managerId) {
          return;
        }
        this.applyDetail(syncedDetail);
        this.detailLoading.set(false);
        this.load({ silent: true });
      },
      error: (err) => {
        this.autoSyncingDetailManagerIds.delete(detail.managerId);
        if (requestId !== this.detailRequestSeq) {
          return;
        }
        this.detailLoading.set(false);
        this.toast.error('Контроль не синхронизирован', apiErrorMessage(err, 'Не удалось автоматически подготовить карточки'));
      }
    });
    return true;
  }

  private applyDetail(detail: ManagerControlManagerDetail): void {
    this.deliveryTracker.cancelAll();
    this.deliveries.set({});
    const visibleIds = new Set(detail.items.flatMap(item => item.examples)
      .filter(card => card.itemStatus !== 'RESOLVED').map(card => card.controlEntityId));
    this.concreteRepairResults.update(results => Object.fromEntries(
      Object.entries(results).filter(([id]) => visibleIds.has(Number(id)))
    ));
    this.detail.set(detail);
    for (const item of detail.items) for (const card of item.examples) this.observeDelivery(card);
    this.detailComments.set(Object.fromEntries(
      detail.items.map((item) => [item.itemId, item.comment ?? ''])
    ));
    this.detailConcreteComments.set(Object.fromEntries(
      detail.items.flatMap((item) => item.examples.map((example) => [
        example.controlEntityId ?? 0,
        example.comment ?? ''
      ])).filter(([id]) => Number(id) > 0)
    ));
    if (this.pendingDetailFocus) {
      afterNextRender(() => {
        if (!this.pendingDetailFocus || this.detailLoading() || this.detail()?.managerId !== detail.managerId) return;
        this.pendingDetailFocus = false;
        const target = this.host.nativeElement.querySelector<HTMLElement>('#manager-control-problem-COMMON_INVOICES');
        target?.focus({ preventScroll: true });
        target?.scrollIntoView?.({ block: 'start' });
      }, { injector: this.injector });
    }
  }

  closeDetails(): void {
    if (this.isPersonalControl()) {
      this.detailPageManagerId.set(null);
      this.clearDetails();
      return;
    }
    if (this.isDetailPage()) {
      void this.router.navigate(['/admin/manager-control']);
      return;
    }
    this.clearDetails();
  }

  layoutTitle(): string {
    return this.isPersonalControl() ? 'Мои замечания' : 'Контроль менеджеров';
  }

  layoutActive(): string {
    return this.isPersonalControl() ? 'manager-control-self' : 'manager-control';
  }

  pageEyebrow(): string {
    return this.isPersonalControl() ? 'MANAGER' : 'ADMIN / OWNER';
  }

  pageTitle(): string {
    return this.isPersonalControl() ? 'Мои замечания' : 'Контроль дня';
  }

  detailBackTitle(): string {
    return this.isPersonalControl() ? 'В личный кабинет' : 'К списку менеджеров';
  }

  embeddedMode(): boolean {
    return this.embedded;
  }

  personalEmbeddedMode(): boolean {
    return this.embeddedMode() && this.isPersonalControl();
  }

  isPersonalControl(): boolean {
    return this.personalControl || this.routePersonalControl;
  }

  personalManagerPerformance(manager: ManagerControlManager): ManagerPerformanceScore | null {
    return manager.managerPerformance ?? (this.personalEmbeddedMode() ? this.managerPerformance : null);
  }

  private clearDetails(): void {
    this.stopRepairResultWatch();
    this.pendingDetailFocus = false;
    this.detail.set(null);
    this.detailError.set(null);
    this.detailLoading.set(false);
    this.detailComments.set({});
    this.detailConcreteComments.set({});
    this.concreteRepairResults.set({});
    this.preparedContactItemIds.set(new Set());
    this.updatingControl.set(false);
  }

  markStage(stage: 'MORNING_DONE' | 'FINAL_CHECK'): void {
    const detail = this.detail();
    if (!detail || this.updatingControl()) {
      return;
    }
    const controlId = this.requireSyncedControlId(detail);
    if (!controlId) {
      return;
    }
    this.updatingControl.set(true);
    this.api.markStage(controlId, { stage }).subscribe({
      next: (updated) => {
        this.applyDetail(updated);
        this.updatingControl.set(false);
        this.toast.success('Этап отмечен', this.stageLabel(stage));
        this.load({ silent: true });
      },
      error: (err) => {
        this.updatingControl.set(false);
        this.toast.error('Этап не сохранен', apiErrorMessage(err, 'Не удалось отметить этап контроля'));
      }
    });
  }

  closeDay(): void {
    const detail = this.detail();
    if (!detail || this.updatingControl()) {
      return;
    }
    const controlId = this.requireSyncedControlId(detail);
    if (!controlId) {
      return;
    }
    const comment = window.prompt('Комментарий к закрытию дня', '') ?? '';
    this.updatingControl.set(true);
    this.api.closeDay(controlId, { comment }).subscribe({
      next: (result) => {
        this.updatingControl.set(false);
        if (result.closed) {
          this.toast.success('Контроль закрыт', `Оценка ${result.qualityGrade ?? '-'} · ${result.qualityScore}`);
        } else {
          this.toast.error('Контроль не закрыт', result.blockers.join('; '));
        }
        this.reloadCurrentDetails();
        this.load({ silent: true });
      },
      error: (err) => {
        this.updatingControl.set(false);
        this.toast.error('Контроль не закрыт', apiErrorMessage(err, 'Не удалось закрыть контроль'));
      }
    });
  }

  canRunDayControlActions(): boolean {
    return !!this.detail()?.dailyControlId;
  }

  dayControlActionTitle(): string {
    if (this.detail()?.dailyControlStatus === 'DAY_OFF') return 'Сегодня выходной';
    return this.canRunDayControlActions()
      ? ''
      : 'Контроль еще синхронизируется';
  }

  dayControlHint(): string {
    const detail = this.detail();
    if (!detail) {
      return '';
    }
    if (detail.dailyControlStatus === 'DAY_OFF') {
      return 'Сегодня выходной. Принимать и закрывать контроль не нужно.';
    }
    if (!detail.dailyControlId) {
      return 'Контроль синхронизируется автоматически. Подождите пару секунд или откройте раздел заново.';
    }
    if (!detail.morningCompletedAt) {
      return 'Нажмите «Принять контроль», когда начали разбирать карточки. Это фиксирует начало работы менеджера.';
    }
    if (!detail.canCloseDay && !detail.closedAt) {
      return 'Контроль закроется автоматически, когда проблемы будут обработаны или завершится день по правилам контроля.';
    }
    return '';
  }

  controlAutoCloseStatus(): string {
    const detail = this.detail();
    if (!detail) {
      return '';
    }
    if (detail.closedAt) {
      return `Контроль закрыт: ${this.formatDateTime(detail.closedAt)}`;
    }
    if (detail.canCloseDay) {
      return 'Готов к автозакрытию в 20:00-05:00';
    }
    return detail.closeBlockers[0] || 'Есть открытые пункты контроля';
  }

  formatDateTime(value: string | null | undefined): string {
    if (!value) {
      return '';
    }
    const date = new Date(value);
    return Number.isNaN(date.getTime())
      ? value
      : date.toLocaleString('ru-RU', { day: '2-digit', month: '2-digit', hour: '2-digit', minute: '2-digit' });
  }

  private requireSyncedControlId(detail: ManagerControlManagerDetail): number | null {
    const controlId = detail.dailyControlId;
    if (typeof controlId === 'number' && Number.isFinite(controlId) && controlId > 0) {
      return controlId;
    }
    this.toast.error('Контроль еще синхронизируется', 'Подождите пару секунд: карточки подготавливаются автоматически.');
    return null;
  }

  markItem(itemId: number | null | undefined, actionType: ManagerControlActionType): void {
    this.markItemWithComment(itemId, actionType, null);
  }

  markDetailItem(item: ManagerControlItemDetail, actionType: ManagerControlActionType): void {
    this.markItemWithComment(item.itemId, actionType, this.detailComments()[item.itemId] ?? item.comment ?? null);
  }

  private markItemWithComment(itemId: number | null | undefined, actionType: ManagerControlActionType, comment: string | null): void {
    if (!itemId || this.isItemUpdating(itemId)) {
      return;
    }
    this.updatingItemIds.update((ids) => new Set(ids).add(itemId));
    this.api.actionItem(itemId, { actionType, comment }).subscribe({
      next: () => {
        this.updatingItemIds.update((ids) => {
          const next = new Set(ids);
          next.delete(itemId);
          return next;
        });
        this.toast.success('Контроль обновлен', this.actionToast(actionType));
        const currentDetail = this.detail();
        if (currentDetail) {
          this.loadDetails(currentDetail.managerId);
        }
        this.load({ silent: true });
      },
      error: (err) => {
        this.updatingItemIds.update((ids) => {
          const next = new Set(ids);
          next.delete(itemId);
          return next;
        });
        this.toast.error('Действие не сохранено', apiErrorMessage(err, 'Не удалось обновить пункт контроля'));
      }
    });
  }

  markConcreteItem(
    example: ManagerControlConcreteItem,
    actionType: ManagerControlActionType,
    options: { manualWorkerNotification?: boolean; comment?: string | null } = {}
  ): void {
    const itemId = example.controlEntityId;
    if (!itemId) {
      this.toast.error('Карточка еще синхронизируется', 'Подождите пару секунд: карточка подготавливается автоматически.');
      return;
    }
    if (this.isConcreteUpdating(itemId)) {
      return;
    }
    if (this.requiresPreparedContact(example, actionType)) {
      if (this.deliveryBlocked(example)) {
        this.toast.error('Сначала проверьте отправку', this.deliveryMessage(example) || 'Результат предыдущей отправки ещё не подтверждён');
        return;
      }
      this.toast.error('Сначала подготовьте сообщение', 'Нажмите «Текст», отправьте его клиенту, затем отметьте действие');
      return;
    }
    const comment = options.comment ?? this.concreteActionComment(example, actionType);
    this.updatingConcreteItemIds.update((ids) => new Set(ids).add(itemId));
    this.api.actionConcreteItem(itemId, {
      actionType,
      comment,
      manualWorkerNotification: options.manualWorkerNotification ?? null
    }).subscribe({
      next: (updated) => {
        this.updatingConcreteItemIds.update((ids) => {
          const next = new Set(ids);
          next.delete(itemId);
          return next;
        });
        const merged = this.patchDetailConcreteItem(example, updated);
        this.showConcreteActionToast(merged, actionType, options);
        if (this.shouldHideConcreteItemAfterAction(merged)) {
          this.removeConcreteItemFromDetail(merged);
        }
      },
      error: (err) => {
        this.updatingConcreteItemIds.update((ids) => {
          const next = new Set(ids);
          next.delete(itemId);
          return next;
        });
        this.toast.error('Действие не сохранено', apiErrorMessage(err, 'Не удалось обновить карточку контроля'));
      }
    });
  }

  async copyContactText(example: ManagerControlConcreteItem): Promise<void> {
    if (this.deliveryBlocked(example)) return;
    const text = this.contactText(example);
    if (!text) {
      this.toast.error('Текст не собран', 'У карточки нет текста для ручной отправки');
      return;
    }
    if (await copyTextToClipboard(text)) {
      const itemId = example.controlEntityId;
      if (itemId) {
        this.preparedContactItemIds.update((ids) => new Set(ids).add(itemId));
      }
      this.toast.success('Текст скопирован', 'Можно отправить клиенту в чат');
    } else {
      this.toast.error('Не удалось скопировать', 'Скопируйте текст вручную из карточки заказа');
    }
  }

  sendClientMessage(example: ManagerControlConcreteItem): void {
    const itemId = example.controlEntityId;
    if (!itemId) {
      this.toast.error('Карточка еще синхронизируется', 'Подождите пару секунд: карточка подготавливается автоматически.');
      return;
    }
    if (this.isConcreteUpdating(itemId) || this.deliveryBlocked(example)) {
      return;
    }
    if (!this.canSendClientMessage(example)) {
      this.toast.error('Сообщение не собрано', 'Для этой карточки нет готового текста клиенту');
      return;
    }
    this.updatingConcreteItemIds.update((ids) => new Set(ids).add(itemId));
    this.api.sendClientMessage(itemId).subscribe({
      next: (updated) => {
        this.updatingConcreteItemIds.update((ids) => {
          const next = new Set(ids);
          next.delete(itemId);
          return next;
        });
        const merged = this.patchDetailConcreteItem(example, updated);
        if (updated.delivery) {
          if (updated.delivery.status === 'SENT' && !updated.delivery.errorCode) {
            this.toast.success('Сообщение отправлено', this.clientMessageOutcomeText(merged));
          } else {
            this.toast.info('Статус отправки', deliveryOperationMessage(updated.delivery) ?? 'Запрос сохранён');
          }
          return;
        }
        this.toast.success('Сообщение отправлено', this.clientMessageOutcomeText(merged));
        if (this.shouldHideConcreteItemAfterAction(merged)) {
          this.removeConcreteItemFromDetail(merged);
        }
        this.load({ silent: true });
      },
      error: (err) => {
        this.updatingConcreteItemIds.update((ids) => {
          const next = new Set(ids);
          next.delete(itemId);
          return next;
        });
        this.toast.error('Сообщение не отправлено', apiErrorMessage(err, 'Не удалось отправить сообщение клиенту'));
      }
    });
  }

  repairConcreteItem(example: ManagerControlConcreteItem): void {
    const itemId = example.controlEntityId;
    if (!itemId) {
      this.toast.error('Карточка еще синхронизируется', 'Подождите пару секунд: карточка подготавливается автоматически.');
      return;
    }
    if (this.isConcreteUpdating(itemId)) {
      return;
    }
    this.clearConcreteRepairResult(itemId);
    this.updatingConcreteItemIds.update((ids) => new Set(ids).add(itemId));
    this.api.repairConcreteItem(itemId).subscribe({
      next: (updated) => this.completeConcreteRepair(example, updated,
        this.isDeliveryReconciliation(example) ? 'Результат отправки проверен' : 'Карточка починена'),
      error: (err) => {
        this.setConcreteUpdating(itemId, false);
        const deliveryCheck = this.isDeliveryReconciliation(example);
        const message = apiErrorMessage(err, deliveryCheck
          ? 'Сейчас не удалось получить результат проверки. Доставка не подтверждена; повторное сообщение заблокировано.'
          : 'Не удалось получить результат автоматической проверки.');
        if (this.isManualChatBindingRepairMessage(message)) {
          this.showManualChatBindingRepairToast(message, example);
          return;
        }
        if (err?.status === 409 || deliveryCheck) {
          this.concreteRepairResults.update(results => ({ ...results,
            [itemId]: { message, deliveryCheck }
          }));
        }
        if (deliveryCheck) this.toast.warning('Результат проверки', message);
        else this.toast.error('Не удалось починить', message);
        if (deliveryCheck) this.watchRepairResult(example);
        this.load({ silent: true });
      }
    });
  }

  isDeliveryReconciliation(example: ManagerControlConcreteItem): boolean {
    return isDeliveryReconciliationCard(example);
  }

  repairActionLabel(example: ManagerControlConcreteItem): string {
    if (this.isConcreteUpdating(example.controlEntityId)) return 'Проверяем…';
    return this.isDeliveryReconciliation(example) ? 'Проверить отправку' : 'Починить';
  }

  /**
   * «Сверка отправки»: an autoresponder send that stayed unconfirmed after the system's own checks and its automatic
   * re-send. The manager of the card decides; the manager's own sends from the card («delivery») are not covered.
   */
  isUncertainDeliveryForHandoff(example: ManagerControlConcreteItem): boolean {
    if (!this.auth.hasAnyRealmRole(['ADMIN', 'OWNER', 'MANAGER'])) return false;
    const automationCard = example.type === 'AUTOMATION_FAILURE' || example.type === 'COMMON_INVOICE_AUTOMATION';
    if (!automationCard && example.type !== 'ORDER' && example.type !== 'WORKER_ORDER_NEW') return false;
    // An order card about the manager's own send («delivery») is checked by «Проверить отправку», not here.
    if (!automationCard && example.delivery) return false;
    // A decision closes the card on the server: a closed card has nothing left to check.
    if (example.itemStatus === 'RESOLVED') return false;
    const reason = [example.reason, example.clientMessageSendBlockedReason].filter(Boolean).join(' ');
    return UNCERTAIN_AUTORESPONDER_SEND.test(reason);
  }

  handoffUncertainDelivery(example: ManagerControlConcreteItem): void {
    const itemId = example.controlEntityId;
    if (!itemId || this.isConcreteUpdating(itemId) || this.deliveryHandoffItem()
      || !this.isUncertainDeliveryForHandoff(example)) return;
    this.setConcreteUpdating(itemId, true);
    this.deliveryHandoffItem.set(example);
  }

  closeDeliveryHandoff(): void {
    const itemId = this.deliveryHandoffItem()?.controlEntityId;
    this.deliveryHandoffItem.set(null);
    if (itemId) this.setConcreteUpdating(itemId, false);
  }

  completeDeliveryHandoff(updated: ManagerControlConcreteItem): void {
    const example = this.deliveryHandoffItem();
    if (!example) return;
    this.patchDetailConcreteItem(example, updated);
    this.closeDeliveryHandoff();
    this.toast.success('Решение сохранено', updated.comment || 'Карточка обновлена.');
    this.load({ silent: true });
  }

  private completeConcreteRepair(
    example: ManagerControlConcreteItem,
    updated: ManagerControlConcreteItem,
    title = 'Карточка починена'
  ): void {
    if (example.controlEntityId) {
      this.clearConcreteRepairResult(example.controlEntityId);
      this.stopTelegramBindingPoll(example.controlEntityId);
    }
    const merged = this.patchDetailConcreteItem(example, updated);
    const deliveryCheck = this.isDeliveryReconciliation(example);
    const operation = managerCardDelivery(merged);
    const receiptConfirmed = operation?.status === 'SENT' && !operation.errorCode;
    const deliveryUncertain = !!operation && (operation.status !== 'SENT' || !!operation.errorCode);
    const comment = /^client_(?:message|reply)_delivery_/.test(merged.comment ?? '') ? null : merged.comment?.trim();
    const completed = !deliveryUncertain && (receiptConfirmed
      || merged.itemStatus === 'RESOLVED' || merged.itemStatus === 'ACTION_TAKEN');
    if (deliveryCheck && !completed) {
      const message = comment
        || this.deliveryMessage(merged)
        || 'Результат отправки пока не подтверждён. Карточка остаётся открытой; повторное сообщение заблокировано.';
      if (merged.controlEntityId) this.concreteRepairResults.update(results => ({ ...results,
        [merged.controlEntityId!]: { message, deliveryCheck: true }
      }));
      this.toast.warning('Проверка ещё не завершена', message);
      this.watchRepairResult(merged);
      this.load({ silent: true });
      return;
    }
    this.toast.success(deliveryCheck && receiptConfirmed ? 'Отправка подтверждена' : title,
      comment || (deliveryCheck ? 'Состояние карточки обновлено по результату проверки.' : 'Проблема устранена автоматически'));
    if (this.shouldHideConcreteItemAfterAction(merged)) {
      this.removeConcreteItemFromDetail(merged);
    }
    this.load({ silent: true });
  }

  private watchRepairResult(card: ManagerControlConcreteItem): void {
    const detail = this.detail(), id = card.controlEntityId;
    if (!detail || !id || !detail.items.some(item => item.examples.some(current =>
      current.controlEntityId === id && current.type === card.type && current.entityId === card.entityId))) return;
    if (!this.isRepairResultBoard(this.repairResultWatch, detail)) this.stopRepairResultWatch();
    this.repairResultWatch ??= { managerId: detail.managerId, controlId: detail.dailyControlId,
      controlDate: detail.controlDate, cards: new Map() };
    this.repairResultWatch.cards.set(id, { expiresAt: Date.now() + REPAIR_RESULT_POLL_TIMEOUT_MS });
    this.deliveryTracker.cancel(id);
    this.scheduleRepairResultRead();
  }

  private isRepairResultBoard(watch: RepairResultWatch | null, detail: ManagerControlManagerDetail | null): boolean {
    return !!watch && !!detail && watch.managerId === detail.managerId
      && watch.controlId === detail.dailyControlId && watch.controlDate === detail.controlDate;
  }

  private stopRepairResultWatch(): void {
    this.repairResultWatch = null;
    if (this.repairResultTimer !== null) window.clearTimeout(this.repairResultTimer);
    this.repairResultTimer = null;
    const read = this.repairResultRead;
    this.repairResultRead = null;
    read?.unsubscribe();
  }

  private scheduleRepairResultRead(): void {
    const watch = this.repairResultWatch;
    if (!watch || this.destroyRef.destroyed) return;
    for (const [id, card] of watch.cards) if (card.expiresAt <= Date.now()) watch.cards.delete(id);
    if (!watch.cards.size || !this.isRepairResultBoard(watch, this.detail())) {
      this.stopRepairResultWatch();
      return;
    }
    if (this.repairResultTimer !== null || this.repairResultRead) return;
    this.repairResultTimer = window.setTimeout(() => {
      this.repairResultTimer = null;
      this.readRepairResults(watch);
    }, REPAIR_RESULT_POLL_INTERVAL_MS);
  }

  private readRepairResults(watch: RepairResultWatch): void {
    if (this.repairResultWatch !== watch || !this.isRepairResultBoard(watch, this.detail())) {
      this.stopRepairResultWatch();
      return;
    }
    for (const [id, card] of watch.cards) if (card.expiresAt <= Date.now()) watch.cards.delete(id);
    if (!watch.cards.size) { this.stopRepairResultWatch(); return; }
    if (document.hidden || this.updatingControl() || this.detailLoading()) {
      this.scheduleRepairResultRead();
      return;
    }
    const requested = new Map(this.detail()!.items.flatMap(item => item.examples)
      .filter(card => !!card.controlEntityId && watch.cards.has(card.controlEntityId!) && !this.isConcreteUpdating(card.controlEntityId))
      .map(card => [card.controlEntityId!, { card, watchEntry: watch.cards.get(card.controlEntityId!) }]));
    if (!requested.size) { this.scheduleRepairResultRead(); return; }
    // One GET for all watched cards. Never repeat repair/send/sync, and never reset form drafts.
    const read = new Subscription();
    this.repairResultRead = read;
    read.add(this.api.managerDetails(watch.managerId).pipe(take(1), timeout(15_000), finalize(() => {
      if (this.repairResultRead === read) this.repairResultRead = null;
      if (this.repairResultWatch === watch) this.scheduleRepairResultRead();
    })).subscribe({
      next: fresh => {
        if (this.repairResultWatch !== watch || !this.isRepairResultBoard(watch, this.detail())) return;
        if (!this.isRepairResultBoard(watch, fresh)) { this.stopRepairResultWatch(); return; }
        const freshCards = new Map(fresh.items.flatMap(item => item.examples).map(card => [card.controlEntityId, card]));
        this.detail.update(current => !current ? current : { ...current, items: current.items.map(item => {
          const examples = item.examples.flatMap(card => {
            const id = card.controlEntityId, sent = id ? requested.get(id) : null;
            if (!id || !sent || sent.card !== card || sent.watchEntry !== watch.cards.get(id) || this.isConcreteUpdating(id)) return [card];
            const updated = freshCards.get(id);
            if (updated && (updated.type !== card.type || updated.entityId !== card.entityId)) {
              watch.cards.delete(id);
              return [card];
            }
            const operation = updated ? managerCardDelivery(updated) : null;
            this.deliveries.update(values => {
              const next = { ...values };
              if (operation) next[id] = operation; else delete next[id];
              return next;
            });
            const confirmed = operation?.status === 'SENT' && !operation.errorCode;
            const handled = updated?.itemStatus === 'ACTION_TAKEN' && !operation && !this.isDeliveryReconciliation(updated);
            if (!updated || updated.itemStatus === 'RESOLVED' || confirmed || handled) {
              watch.cards.delete(id);
              this.clearConcreteRepairResult(id);
            }
            // Disappearance proves only a changed current list, never a delivery receipt.
            return !updated || updated.itemStatus === 'RESOLVED'
              || (confirmed || handled) && this.shouldHideConcreteItemAfterAction(updated) ? [] : [updated];
          });
          const removed = item.examples.length - examples.length;
          return { ...item, examples, count: Math.max(0, item.count - removed),
            hiddenExampleCount: Math.max(0, (item.hiddenExampleCount ?? 0) - removed) };
        }) });
      },
      error: err => {
        if (this.repairResultWatch === watch && [401, 403, 404].includes(err?.status)) this.stopRepairResultWatch();
        // A failed read leaves the acknowledged card/result intact; it cannot imply delivery failure.
      }
    }));
  }

  private setConcreteUpdating(itemId: number, updating: boolean): void {
    this.updatingConcreteItemIds.update((ids) => {
      const next = new Set(ids);
      if (updating) {
        next.add(itemId);
      } else {
        next.delete(itemId);
      }
      return next;
    });
  }

  private isManualChatBindingRepairMessage(message: string): boolean {
    const normalized = (message ?? '').toLowerCase();
    return normalized.includes('telegram-группа пока не привязана')
      || normalized.includes('max-группа пока не привязана')
      || normalized.includes('whatsapp-группа пока не привязана')
      || normalized.includes('если починка не помогла');
  }

  private showManualChatBindingRepairToast(message: string, example: ManagerControlConcreteItem): void {
    const url = this.firstExternalUrl(message);
    const normalizedMessage = message.toLowerCase();
    const telegram = normalizedMessage.includes('telegram');
    const max = normalizedMessage.includes('max');
    const title = telegram
      ? 'Привяжите Telegram-группу'
      : max
        ? 'Жду привязку MAX'
        : 'Жду привязку группы';

    if (telegram && url) {
      const command = telegramGroupLinkCommand(url);
      this.toast.info(
        title,
        'Если бот еще не добавлен — откройте привязку и выберите группу. Если бот уже в группе — отправьте в ней одноразовую команду. После подтверждения задача повторится автоматически.',
        [
          {
            label: 'Открыть привязку',
            callback: () => {
              this.startTelegramBindingPoll(example);
              window.open(url, '_blank', 'noopener,noreferrer');
            }
          },
          ...(command ? [{
            label: 'Скопировать команду',
            callback: () => {
              this.startTelegramBindingPoll(example);
              void copyTextToClipboard(command).then((copied) => {
                if (copied) {
                  this.toast.success('Команда скопирована', 'Отправьте ее в нужной Telegram-группе в течение 15 минут.');
                }
              });
            }
          }] : [])
        ]
      );
      return;
    }

    if (max && url) {
      const command = maxGroupLinkCommand(url);
      this.toast.info(
        title,
        'Если бота ещё нет в группе — откройте привязку, запустите бота и добавьте его администратором. Если бот уже в группе (одна группа на несколько филиалов) — отправьте в ней одноразовую команду. Затем нажмите «Починить» ещё раз.',
        [
          {
            label: 'Открыть привязку',
            callback: () => window.open(url, '_blank', 'noopener,noreferrer')
          },
          ...(command ? [{
            label: 'Скопировать команду',
            callback: () => {
              void copyTextToClipboard(command).then((copied) => {
                if (copied) {
                  this.toast.success('Команда скопирована', 'Отправьте её в нужной MAX-группе. Команда одноразовая: если открыли ссылку, нажмите «Починить» ещё раз.');
                }
              });
            }
          }] : [])
        ]
      );
      return;
    }

    this.toast.info(
      title,
      message,
      url
        ? {
            label: 'Скопировать ссылку',
            callback: () => {
              void copyTextToClipboard(url).then((copied) => {
                if (copied) {
                  this.toast.success('Ссылка скопирована');
                }
              });
            }
          }
        : undefined
    );
  }

  private startTelegramBindingPoll(example: ManagerControlConcreteItem): void {
    const itemId = example.controlEntityId;
    if (!itemId || this.telegramBindingPollTimers.has(itemId)) {
      return;
    }

    const startedAt = Date.now();
    this.setConcreteUpdating(itemId, true);
    const poll = (): void => {
      this.api.repairConcreteItem(itemId).subscribe({
        next: (updated) => this.completeConcreteRepair(example, updated, 'Telegram-группа привязана'),
        error: (err) => {
          const message = apiErrorMessage(err, 'Не удалось проверить Telegram-привязку');
          if (this.isManualChatBindingRepairMessage(message)
            && Date.now() - startedAt < TELEGRAM_BINDING_POLL_TIMEOUT_MS) {
            const timer = window.setTimeout(poll, TELEGRAM_BINDING_POLL_INTERVAL_MS);
            this.telegramBindingPollTimers.set(itemId, timer);
            return;
          }

          this.stopTelegramBindingPoll(itemId);
          if (this.isManualChatBindingRepairMessage(message)) {
            this.toast.warning(
              'Привязка не подтверждена',
              'Нажмите «Привязать Telegram» еще раз: одноразовая ссылка или команда действует 15 минут.'
            );
          } else {
            this.toast.error('Не удалось повторить задачу', message);
            this.load({ silent: true });
          }
        }
      });
    };

    const timer = window.setTimeout(poll, TELEGRAM_BINDING_POLL_INTERVAL_MS);
    this.telegramBindingPollTimers.set(itemId, timer);
  }

  private stopTelegramBindingPoll(itemId: number): void {
    const timer = this.telegramBindingPollTimers.get(itemId);
    if (timer !== undefined) {
      window.clearTimeout(timer);
      this.telegramBindingPollTimers.delete(itemId);
    }
    this.setConcreteUpdating(itemId, false);

  }
  private firstExternalUrl(message: string): string {
    const match = (message ?? '').match(/https?:\/\/[^\s»"')]+/i);
    return match ? match[0].replace(/[.,;:!?]+$/, '') : '';
  }

  requestWorkerTask(example: ManagerControlConcreteItem): void {
    const itemId = example.controlEntityId;
    if (itemId && !this.detailConcreteComment(itemId)) {
      this.updateConcreteComment(itemId, this.workerTaskRequestComment(example));
    }
    this.markConcreteItem(example, 'ACTION_TAKEN', { manualWorkerNotification: true });
  }

  markUnansweredNoResponseNeeded(example: ManagerControlConcreteItem): void {
    const itemId = example.controlEntityId;
    const comment = itemId ? this.detailConcreteComment(itemId).trim() : '';
    this.markConcreteItem(example, 'ACKNOWLEDGED', {
      comment: comment || 'Сообщение клиента не требует ответа'
    });
  }

  deferUnansweredMessage(example: ManagerControlConcreteItem): void {
    const itemId = example.controlEntityId;
    const comment = itemId ? this.detailConcreteComment(itemId).trim() : '';
    this.markConcreteItem(example, 'DEFERRED', {
      comment: comment || 'Нужно продолжить обработку сообщения клиента'
    });
  }

  /** «Ответил в другом мессенджере»: the card comment is the claim the owner checks afterwards. */
  markUnansweredAnsweredOutsideChat(example: ManagerControlConcreteItem): void {
    const itemId = example.controlEntityId;
    if (!itemId || this.isConcreteUpdating(itemId)) {
      return;
    }
    const comment = this.detailConcreteComment(itemId).trim();
    if (comment.length < 10) {
      this.toast.warning(
        'Нужен комментарий',
        'Напишите в комментарии по карточке, где и когда вы ответили клиенту. Владелец проверит этот ответ.'
      );
      return;
    }
    if (!window.confirm(
      'Закрыть карточку: вы ответили клиенту в другом мессенджере?\n\n'
      + `Комментарий: ${comment}\n\n`
      + 'Сообщение не будет считаться проигнорированным, а владелец или администратор проверит ваш ответ.'
    )) {
      return;
    }
    this.setConcreteUpdating(itemId, true);
    this.api.markClientMessageAnsweredOutsideChat(itemId, comment).subscribe({
      next: (updated) => {
        this.setConcreteUpdating(itemId, false);
        const merged = this.patchDetailConcreteItem(example, updated);
        this.toast.success('Ответ вне чата записан', 'Карточка закрыта, владелец проверит ваш комментарий');
        if (this.shouldHideConcreteItemAfterAction(merged)) {
          this.removeConcreteItemFromDetail(merged);
        }
        this.load({ silent: true });
      },
      error: (err) => {
        this.setConcreteUpdating(itemId, false);
        this.toast.error('Не удалось записать ответ', apiErrorMessage(err, 'Повторите действие'));
      }
    });
  }

  readonly staleChatInviteResults = signal<Record<number, { message: string; inviteUrl: string | null }>>({});

  staleChatInviteResult(example: ManagerControlConcreteItem): { message: string; inviteUrl: string | null } | null {
    return example.controlEntityId ? this.staleChatInviteResults()[example.controlEntityId] ?? null : null;
  }

  /** «Ссылка-приглашение устарела»: reads the current invite if possible; changes and sends nothing. */
  reportStaleChatInvite(example: ManagerControlConcreteItem): void {
    const itemId = example.controlEntityId;
    if (!itemId || this.isConcreteUpdating(itemId)) {
      return;
    }
    if (!window.confirm(
      'Ссылка на чат компании не открывает группу?\n\n'
      + 'Система попробует получить актуальную ссылку-приглашение через подключённый аккаунт компании. '
      + 'Привязка группы и ссылка в компании не меняются, никому ничего не отправляется.'
    )) {
      return;
    }
    this.setConcreteUpdating(itemId, true);
    this.api.reportStaleChatInvite(itemId).subscribe({
      next: (result) => {
        this.setConcreteUpdating(itemId, false);
        if (result.item) {
          this.patchDetailConcreteItem(example, result.item);
        }
        this.staleChatInviteResults.update((results) => ({
          ...results,
          [itemId]: { message: result.message, inviteUrl: result.inviteUrl ?? null }
        }));
        if (result.inviteUrl) {
          this.toast.info('Найдена актуальная ссылка', 'Откройте её в карточке, чтобы войти в группу и ответить клиенту');
        } else {
          this.toast.info('Актуальная ссылка не получена', 'Ответьте клиенту из карточки кнопкой «Ответить клиенту сейчас»');
        }
      },
      error: (err) => {
        this.setConcreteUpdating(itemId, false);
        this.toast.error('Не удалось проверить ссылку', apiErrorMessage(err, 'Повторите действие'));
      }
    });
  }

  verifyUnansweredReply(example: ManagerControlConcreteItem): void {
    const itemId = example.controlEntityId;
    const detail = this.detail();
    if (!itemId || !detail || this.isConcreteUpdating(itemId)) {
      return;
    }
    this.updatingConcreteItemIds.update((ids) => new Set(ids).add(itemId));
    this.api.reconcileClientMessages(detail.managerId).subscribe({
      next: (result) => {
        this.updatingConcreteItemIds.update((ids) => {
          const next = new Set(ids);
          next.delete(itemId);
          return next;
        });
        // GET serves the previous snapshot. Rebuild the cards even if a different question survived.
        if (this.detail()?.managerId === detail.managerId) {
          this.syncDetails(detail.managerId, result.closedItems);
        }
      },
      error: (err) => {
        this.updatingConcreteItemIds.update((ids) => {
          const next = new Set(ids);
          next.delete(itemId);
          return next;
        });
        this.toast.error('Не удалось проверить чат', apiErrorMessage(err, 'Повторите проверку позже'));
      }
    });
  }

  markUnansweredAsStaffMessage(example: ManagerControlConcreteItem): void {
    const itemId = example.controlEntityId;
    if (!itemId || this.isConcreteUpdating(itemId)) {
      return;
    }
    const comment = this.detailConcreteComment(itemId).trim();
    this.updatingConcreteItemIds.update((ids) => new Set(ids).add(itemId));
    this.api.markClientMessageAsStaff(itemId, comment).subscribe({
      next: (updated) => {
        this.updatingConcreteItemIds.update((ids) => {
          const next = new Set(ids);
          next.delete(itemId);
          return next;
        });
        const merged = this.patchDetailConcreteItem(example, updated);
        this.toast.success('Отправитель сохранён', 'Следующие сообщения сотрудника не попадут в клиентские');
        if (this.shouldHideConcreteItemAfterAction(merged)) {
          this.removeConcreteItemFromDetail(merged);
        }
        this.load({ silent: true });
      },
      error: (err) => {
        this.updatingConcreteItemIds.update((ids) => {
          const next = new Set(ids);
          next.delete(itemId);
          return next;
        });
        this.toast.error('Не удалось исправить отправителя', apiErrorMessage(err, 'Повторите действие'));
      }
    });
  }

  unansweredReplyDraft(itemId: number | null | undefined): string {
    return itemId ? this.unansweredReplyDrafts()[itemId] ?? '' : '';
  }

  updateUnansweredReplyDraft(itemId: number | null | undefined, value: string): void {
    if (!itemId) {
      return;
    }
    this.unansweredReplyDrafts.update((drafts) => ({ ...drafts, [itemId]: value }));
  }

  suggestUnansweredReply(example: ManagerControlConcreteItem): void {
    const itemId = example.controlEntityId;
    if (!itemId || this.isConcreteUpdating(itemId)) {
      return;
    }
    this.updatingConcreteItemIds.update((ids) => new Set(ids).add(itemId));
    this.api.suggestClientReply(itemId).subscribe({
      next: (suggestion) => {
        this.updatingConcreteItemIds.update((ids) => {
          const next = new Set(ids);
          next.delete(itemId);
          return next;
        });
        this.updateUnansweredReplyDraft(itemId, suggestion.message);
        this.toast.success('Черновик подготовлен', 'Проверьте факты и отредактируйте ответ перед отправкой');
      },
      error: (err) => {
        this.updatingConcreteItemIds.update((ids) => {
          const next = new Set(ids);
          next.delete(itemId);
          return next;
        });
        this.toast.error('Черновик не подготовлен', apiErrorMessage(err, 'Введите ответ вручную'));
      }
    });
  }

  sendUnansweredReply(example: ManagerControlConcreteItem): void {
    const itemId = example.controlEntityId;
    const message = this.unansweredReplyDraft(itemId).trim();
    if (!itemId) {
      this.toast.error('Карточка еще синхронизируется', 'Подождите пару секунд: карточка подготавливается автоматически.');
      return;
    }
    if (this.isConcreteUpdating(itemId) || this.deliveryBlocked(example)) {
      return;
    }
    if (!message) {
      this.toast.error('Введите ответ', 'Поле ответа клиенту пустое');
      return;
    }
    this.updatingConcreteItemIds.update((ids) => new Set(ids).add(itemId));
    this.api.replyToClientMessage(itemId, { message }).subscribe({
      next: (updated) => {
        this.updatingConcreteItemIds.update((ids) => {
          const next = new Set(ids);
          next.delete(itemId);
          return next;
        });
        this.unansweredReplyDrafts.update((drafts) => {
          const next = { ...drafts };
          delete next[itemId];
          return next;
        });
        const merged = this.patchDetailConcreteItem(example, updated);
        if (updated.delivery) {
          if (updated.delivery.status === 'SENT' && !updated.delivery.errorCode) {
            this.toast.success('Ответ отправлен', this.clientMessageOutcomeText(merged));
          } else {
            this.toast.info('Статус ответа', deliveryOperationMessage(updated.delivery) ?? 'Запрос сохранён');
          }
          return;
        }
        this.toast.success('Ответ отправлен', this.clientMessageOutcomeText(merged));
        if (this.shouldHideConcreteItemAfterAction(merged)) {
          this.removeConcreteItemFromDetail(merged);
        }
        this.load({ silent: true });
      },
      error: (err) => {
        this.updatingConcreteItemIds.update((ids) => {
          const next = new Set(ids);
          next.delete(itemId);
          return next;
        });
        this.toast.error('Ответ не отправлен', apiErrorMessage(err, 'Не удалось отправить ответ клиенту'));
      }
    });
  }

  resolveRisk(example: ManagerControlConcreteItem): void {
    this.updateRiskIncident(example, 'VERIFIED');
  }

  ignoreRisk(example: ManagerControlConcreteItem): void {
    this.updateRiskIncident(example, 'FALSE_POSITIVE');
  }

  requestRiskExplanation(example: ManagerControlConcreteItem): void {
    const itemId = example.controlEntityId;
    if (itemId && !this.detailConcreteComment(itemId)) {
      this.updateConcreteComment(itemId, this.workerTaskRequestComment(example));
    }
    this.markConcreteItem(example, 'ACTION_TAKEN', { manualWorkerNotification: true });
  }

  confirmRiskViolation(example: ManagerControlConcreteItem): void {
    this.updateRiskIncident(example, 'VIOLATION_CONFIRMED', 1);
  }

  requestControlCardExplanation(example: ManagerControlConcreteItem): void {
    const itemId = example.controlEntityId;
    if (itemId && !this.detailConcreteComment(itemId)) {
      this.updateConcreteComment(itemId, this.workerTaskRequestComment(example));
    }
    this.markConcreteItem(example, 'ACTION_TAKEN', { manualWorkerNotification: true });
  }

  markControlCardViolation(example: ManagerControlConcreteItem): void {
    const itemId = example.controlEntityId;
    if (itemId && !this.detailConcreteComment(itemId)) {
      this.updateConcreteComment(itemId, 'Нарушение / штраф. Требуется фиксация результата менеджером.');
    }
    this.markConcreteItem(example, 'ACTION_TAKEN');
  }

  contactText(example: ManagerControlConcreteItem): string {
    return (example.contactText ?? '').trim();
  }

  chatUrl(example: ManagerControlConcreteItem): string {
    return (example.chatUrl ?? '').trim();
  }

  statusChatUrl(example: ManagerControlConcreteItem): string {
    const status = (example.status ?? '').trim().toLowerCase();
    if (!['telegram', 'whatsapp', 'max'].includes(status)) {
      return '';
    }
    return this.chatUrl(example);
  }

  canContactOrder(example: ManagerControlConcreteItem): boolean {
    return example.type === 'ORDER' && !!this.contactText(example);
  }

  isUnansweredClientMessage(example: ManagerControlConcreteItem): boolean {
    return example.type === 'CLIENT_CHAT_UNANSWERED';
  }

  canReplyToClientMessage(example: ManagerControlConcreteItem): boolean {
    return this.isUnansweredClientMessage(example) || this.isClientChatAudit(example);
  }

  clientChatPlatformLabel(example: ManagerControlConcreteItem): string {
    const source = `${example.subtitle ?? ''} ${example.status ?? ''}`.toLowerCase();
    if (source.includes('whatsapp')) {
      return 'WhatsApp';
    }
    if (source.includes('telegram')) {
      return 'Telegram';
    }
    if (/\bmax\b|макс/i.test(source)) {
      return 'MAX';
    }
    return 'Чат';
  }

  canSendClientMessage(example: ManagerControlConcreteItem): boolean {
    return (example.type === 'ORDER' || example.type === 'WORKER_ORDER_NEW') && !!this.contactText(example);
  }

  isChatBindingIssue(example: ManagerControlConcreteItem): boolean {
    const reason = (example.reason ?? '').toLowerCase();
    return example.type === 'ORDER'
      && reason.includes('не привязан')
      && (
        reason.includes('whatsapp-группа')
        || reason.includes('telegram-группа')
        || reason.includes('max-группа')
        || reason.includes('группа из ссылки')
      );
  }

  isTelegramBindingFailure(example: ManagerControlConcreteItem): boolean {
    return isTelegramBindingAutomationIssue(example);
  }

  canRepairAutomationIssue(example: ManagerControlConcreteItem): boolean {
    const reason = (example.reason ?? '').toLowerCase();
    if (example.status === 'Не отправлено'
        && (example.type === 'AUTOMATION_FAILURE' || example.type === 'COMMON_INVOICE_AUTOMATION')) return false;
    if (isDeliveryReconciliationCard(example)) return true;
    if (this.isAutomationWaitingForSlot(example)) {
      return false;
    }
    if (example.type === 'ORDER_PAYMENT_INTEGRITY') {
      return true;
    }
    if (example.type === 'AUTOMATION_FAILURE' || example.type === 'COMMON_INVOICE_AUTOMATION') {
      return true;
    }
    if (example.type === 'COMMON_INVOICE') {
      return isExplicitlyRepairableCommonInvoiceReason(example.reason);
    }
    if (example.type === 'TELEGRAM_CHAT') {
      return true;
    }
    if (example.type === 'PUBLICATION_DATE_REVIEW') {
      return true;
    }
    const repairableChatBinding = this.isChatBindingIssue(example);
    const repairableWaitingClient = example.type === 'WORKER_ORDER_NEW'
      && this.isWaitingForClientExample(example)
      && (
        reason.includes('client_text_reminder')
        || reason.includes('снимите статус')
        || reason.includes('автоответчик не отправляет')
      );
    const repairableOrderQueue = (example.type === 'ORDER' || example.type === 'WORKER_ORDER_CORRECT')
      && !reason.includes('не может отправить сообщение')
      && !reason.includes('не привязан')
      && (
        reason.includes('записи в очереди')
        || reason.includes('нет активного')
        || reason.includes('нет активной')
        || reason.includes('автоответчик не обработал')
        || reason.includes('автоответчик не закрыл')
      );
    return repairableChatBinding || repairableWaitingClient || repairableOrderQueue;
  }

  isAutomationWaitingForSlot(example: ManagerControlConcreteItem): boolean {
    const automationQueueType = example.type === 'ORDER'
      || example.type === 'WORKER_ORDER_NEW'
      || example.type === 'WORKER_ORDER_CORRECT';
    return automationQueueType
      && isAutomationWaitingForSlotReason(example.reason, this.clock());
  }

  automationWaitingSlotText(example: ManagerControlConcreteItem): string {
    const slot = this.automationWaitingSlotDate(example);
    if (!slot) {
      return 'очередь исправна, отправка продолжится автоматически';
    }
    const day = String(slot.getDate()).padStart(2, '0');
    const month = String(slot.getMonth() + 1).padStart(2, '0');
    const hours = String(slot.getHours()).padStart(2, '0');
    const minutes = String(slot.getMinutes()).padStart(2, '0');
    return `следующая попытка ${day}.${month} в ${hours}:${minutes}`;
  }

  private automationWaitingSlotDate(example: ManagerControlConcreteItem): Date | null {
    return automationWaitingSlotDate(example.reason);
  }

  isContactTextCopied(example: ManagerControlConcreteItem): boolean {
    const itemId = example.controlEntityId;
    return !!itemId && this.preparedContactItemIds().has(itemId);
  }

  requiresPreparedContact(example: ManagerControlConcreteItem, actionType: ManagerControlActionType): boolean {
    return actionType === 'ACTION_TAKEN'
      && this.canContactOrder(example)
      && (this.deliveryBlocked(example) || !this.isContactTextCopied(example));
  }

  concreteActionComment(example: ManagerControlConcreteItem, actionType: ManagerControlActionType): string | null {
    const itemId = example.controlEntityId;
    const existing = itemId ? this.detailConcreteComment(itemId).trim() : '';
    if (existing) {
      return existing;
    }
    const previous = (example.comment ?? '').trim();
    if (previous) {
      return previous;
    }
    return null;
  }

  isConcreteActionDisabled(example: ManagerControlConcreteItem, actionType: ManagerControlActionType): boolean {
    return this.isConcreteUpdating(example.controlEntityId)
      || this.requiresPreparedContact(example, actionType)
      || this.requiresWorkerExplanationBeforeDone(example, actionType)
      || this.requiresClientAuditComment(example, actionType);
  }

  concreteActionTitle(example: ManagerControlConcreteItem, actionType: ManagerControlActionType, fallback: string): string {
    if (actionType === 'ACTION_TAKEN' && this.canContactOrder(example) && this.deliveryBlocked(example)) {
      return this.deliveryMessage(example) || 'Сначала проверьте результат предыдущей отправки';
    }
    if (example.type === 'COMMON_INVOICE' && actionType === 'ACTION_TAKEN') {
      return 'Проверить текущее состояние счёта и закрыть карточку, если проблема устранена';
    }
    if (actionType === 'ACTION_TAKEN' && this.isOwnerCheckHandoff(example)) {
      return 'Передать владельцу: ответ вне чата подтверждает владелец или администратор';
    }
    if (example.type === 'CLIENT_CHAT_AUDIT' && actionType === 'ACTION_TAKEN') {
      return 'Укажите в комментарии найденный ответ или выполненное действие';
    }
    if (this.requiresPreparedContact(example, actionType)) {
      return 'Сначала нажмите «Текст» и отправьте сообщение клиенту';
    }
    if (this.requiresWorkerExplanationBeforeDone(example, actionType)) {
      return 'Сначала запросите пояснение специалиста';
    }
    if (actionType === 'ACTION_TAKEN' && this.canRequestWorkerTask(example) && example.workerExplanationAt) {
      return 'Ответ специалиста получен, скрыть до повторной проверки';
    }
    return fallback;
  }

  isClientChatAudit(example: ManagerControlConcreteItem): boolean {
    return example.type === 'CLIENT_CHAT_AUDIT';
  }

  clientAuditSender(example: ManagerControlConcreteItem): string {
    const reason = (example.reason ?? '').trim();
    const separator = reason.indexOf(':');
    const sender = separator > 0 ? reason.slice(0, separator).trim() : '';
    return sender || 'Клиент';
  }

  clientAuditMessage(example: ManagerControlConcreteItem): string {
    const message = (example.contactText ?? '').trim();
    if (message) {
      return message;
    }
    const reason = (example.reason ?? '').trim();
    const separator = reason.indexOf(':');
    const fallback = separator >= 0 ? reason.slice(separator + 1) : reason;
    return fallback
      .replace(/\.\s*Укажите в комментарии найденный ответ или выполненное действие\.?$/i, '')
      .trim() || 'Текст сообщения не найден. Откройте переписку для проверки.';
  }

  /** Chat-link card of a bound WhatsApp group whose stored invite no longer opens it. */
  isStaleWhatsAppInvite(example: ManagerControlConcreteItem): boolean {
    return example.type === 'COMPANY_CHAT_BINDING' && (example.reason ?? '').includes(STALE_WHATSAPP_INVITE_MARKER);
  }

  /** The connected account administers the group and sees its current invite (the card's chat link). */
  hasCurrentWhatsAppInvite(example: ManagerControlConcreteItem): boolean {
    return this.isStaleWhatsAppInvite(example) && (example.reason ?? '').includes(CURRENT_WHATSAPP_INVITE_MARKER);
  }

  /** Audit card of a manager's answer outside the chat: only an owner or administrator confirms it. */
  isClientChatOwnerCheck(example: ManagerControlConcreteItem): boolean {
    return example.type === 'CLIENT_CHAT_AUDIT' && example.status === CLIENT_CHAT_OWNER_CHECK_STATUS;
  }

  clientAuditOwnerClaim(example: ManagerControlConcreteItem): string {
    const reason = example.reason ?? '';
    const start = reason.indexOf(CLIENT_CHAT_OWNER_CLAIM_PREFIX);
    if (start < 0) {
      return '';
    }
    const from = start + CLIENT_CHAT_OWNER_CLAIM_PREFIX.length;
    const end = reason.indexOf('»', from);
    return (end < 0 ? reason.slice(from) : reason.slice(from, end)).trim();
  }

  /** A manager hands their own claim over to the owner; the owner records the check result. */
  isOwnerCheckHandoff(example: ManagerControlConcreteItem): boolean {
    return this.isClientChatOwnerCheck(example) && !this.canManageDailySummary();
  }

  private requiresClientAuditComment(
    example: ManagerControlConcreteItem,
    actionType: ManagerControlActionType
  ): boolean {
    if (example.type !== 'CLIENT_CHAT_AUDIT' || actionType !== 'ACTION_TAKEN' || this.isOwnerCheckHandoff(example)) {
      return false;
    }
    const itemId = example.controlEntityId;
    return !itemId || !this.detailConcreteComment(itemId).trim();
  }

  markConcreteDone(example: ManagerControlConcreteItem): void {
    if (this.canRequestWorkerTask(example) && example.workerExplanationAt) {
      this.markConcreteItem(example, 'ACTION_TAKEN', {
        comment: this.workerAnswerControlComment(example)
      });
      return;
    }
    this.markConcreteItem(example, 'ACTION_TAKEN');
  }

  private requiresWorkerExplanationBeforeDone(
    example: ManagerControlConcreteItem,
    actionType: ManagerControlActionType
  ): boolean {
    return actionType === 'ACTION_TAKEN'
      && this.canRequestWorkerTask(example)
      && this.workerRequiresExplanation(example)
      && !example.workerExplanationAt;
  }

  contactFollowUpHint(example: ManagerControlConcreteItem): string {
    if (this.deliveryBlocked(example)) {
      return this.deliveryMessage(example) || 'Сначала проверьте результат предыдущей отправки';
    }
    if (this.isAutomationWaitingForSlot(example)) {
      return this.automationWaitingSlotText(example);
    }
    if (example.followUpAt) {
      return `скроется до ${new Date(example.followUpAt).toLocaleString('ru-RU', {
        day: '2-digit',
        month: '2-digit',
        hour: '2-digit',
        minute: '2-digit'
      })}`;
    }
    if (this.canRepairAutomationIssue(example)) {
      return 'система проверит причину и обновит карточку по подтверждённому результату';
    }
    return 'отправит и скроет до повторной проверки';
  }

  canRequestWorkerTask(example: ManagerControlConcreteItem): boolean {
    return example.type === 'RISK'
      || example.type === 'BAD_REVIEW_TASK'
      || example.type === 'RECOVERY_TASK'
      || example.type === 'PUBLISH_REVIEW'
      || example.type === 'NAGUL_REVIEW'
      || example.type === 'WORKER_ORDER_NEW'
      || example.type === 'WORKER_ORDER_CORRECT';
  }

  canOpenOrderFromWorkerTask(example: ManagerControlConcreteItem): boolean {
    return this.canRequestWorkerTask(example)
      && example.type !== 'RISK'
      && this.detailExamplePrimaryUrl(example, null) !== '#';
  }

  canShowWorkerClientAction(example: ManagerControlConcreteItem): boolean {
    return this.canRequestWorkerTask(example)
      && !!this.chatUrl(example);
  }

  workerTaskRequestComment(example: ManagerControlConcreteItem): string {
    if (!this.workerRequiresExplanation(example)) {
      return `Специалисту отправлено напоминание: ${this.workerProblemLabel(example)}. Повторный контроль завтра.`;
    }
    return `Специалисту отправлен запрос на пояснение: ${this.workerProblemLabel(example)}. Повторный контроль через 3 ч.`;
  }

  workerAnswerControlComment(example: ManagerControlConcreteItem): string {
    const explanation = (example.workerExplanation ?? '').trim();
    return explanation
      ? `Ответ специалиста получен: ${explanation}. Под контролем до повторной проверки.`
      : 'Ответ специалиста получен. Под контролем до повторной проверки.';
  }

  workerRequestButtonLabel(example: ManagerControlConcreteItem): string {
    if (!this.workerRequiresExplanation(example)) {
      return example.workerNotificationSentAt ? 'Напомнили' : 'Напомнить';
    }
    if (example.workerExplanationAt) {
      return 'Ответ получен';
    }
    if (this.isWorkerWaitingForExplanation(example)) {
      return 'Ждем ответ';
    }
    if (this.isWorkerNotificationFailed(example)) {
      return 'Повторить запрос';
    }
    return 'Запросить пояснение';
  }

  workerRequiresExplanation(example: ManagerControlConcreteItem): boolean {
    if (example.type === 'RISK') {
      return true;
    }
    return this.canRequestWorkerTask(example)
      && (example.ageDays == null || example.ageDays >= 2);
  }

  workerProblemLabel(example: ManagerControlConcreteItem): string {
    switch (example.type) {
      case 'RECOVERY_TASK':
        return 'проверьте восстановление';
      case 'BAD_REVIEW_TASK':
        return 'проверьте плохой отзыв';
      case 'PUBLISH_REVIEW':
        return 'проверьте публикацию';
      case 'NAGUL_REVIEW':
        return 'проверьте выгул';
      case 'WORKER_ORDER_NEW':
        return 'подготовьте текст нового заказа';
      case 'WORKER_ORDER_CORRECT':
        return 'проверьте коррекцию';
      case 'RISK':
        return 'проверьте открытый риск';
      default:
        return 'проверьте проблему';
    }
  }

  controlCardSpecialist(example: ManagerControlConcreteItem): string {
    const explicitName = (example.specialistName ?? '').trim();
    if (explicitName) {
      return explicitName;
    }
    if (example.type === 'COMMON_INVOICE') {
      return '-';
    }
    if (example.type === 'ORDER') {
      return '-';
    }
    return this.specialistNameFromText(example.subtitle)
      || this.specialistNameFromText(example.reason)
      || '-';
  }

  controlCardOrder(example: ManagerControlConcreteItem): string {
    return this.controlCardOrderUrl(example) ? 'Перейти' : '-';
  }

  controlCardOrderUrl(example: ManagerControlConcreteItem): string {
    if (example.type === 'COMMON_INVOICE') {
      return this.commonInvoiceOrdersUrl(example);
    }
    const orderId = this.controlCardOrderId(example);
    if (orderId) {
      return this.orderListUrlForControlCard(example, orderId);
    }
    const url = this.detailExamplePrimaryUrl(example, null);
    return url === '#' ? '' : url;
  }

  controlCardReview(example: ManagerControlConcreteItem): string {
    return this.controlCardReviewUrl(example) ? 'Перейти' : '-';
  }

  controlCardReviewUrl(example: ManagerControlConcreteItem): string {
    const url = this.detailExamplePrimaryUrl(example, null);
    return url === '#' ? '' : url;
  }

  controlCardCompanyUrl(example: ManagerControlConcreteItem): string {
    if (!this.isChatBindingIssue(example)) {
      return '';
    }
    const targetUrl = (example.targetUrl ?? '').trim();
    if (targetUrl.startsWith('/companies') && !this.hasNumericCompanyKeyword(targetUrl)) {
      return targetUrl;
    }
    const keyword = (example.companyTitle ?? example.title ?? '').trim()
      || (this.isPositiveNumber(example.companyId) ? String(example.companyId) : '');
    if (!keyword) {
      return '';
    }
    const params = new URLSearchParams({
      section: 'companies',
      status: 'Все',
      keyword,
      pageNumber: '0',
      pageSize: '10',
      sortDirection: 'desc'
    });
    return `/companies?${params.toString()}`;
  }

  private hasNumericCompanyKeyword(url: string): boolean {
    const query = url.split('?')[1] ?? '';
    if (!query) {
      return false;
    }
    const keyword = new URLSearchParams(query).get('keyword')?.trim() ?? '';
    return /^\d+$/.test(keyword);
  }

  private controlCardOrderId(example: ManagerControlConcreteItem): number | null {
    if (this.isOrderEntityType(example.type) && this.isPositiveNumber(example.entityId)) {
      return example.entityId;
    }

    const url = (example.targetUrl ?? '').trim();
    const pathMatch = url.match(/\/(?:manager\/)?orders\/\d+\/(\d+)(?:[/?#]|$)/);
    if (pathMatch) {
      return Number(pathMatch[1]);
    }

    const keyword = this.urlParam(url, 'keyword');
    if (keyword && /^\d+$/.test(keyword)) {
      return Number(keyword);
    }

    return null;
  }

  private orderListUrlForControlCard(example: ManagerControlConcreteItem, orderId: number): string {
    const params = new URLSearchParams({
      status: this.controlCardOrderStatus(example),
      keyword: String(orderId),
      pageNumber: '0',
      pageSize: '10',
      sortDirection: 'desc'
    });
    const managerId = this.urlParam(example.targetUrl, 'managerId');
    const control = this.urlParam(example.targetUrl, 'control');
    if (managerId && /^\d+$/.test(managerId)) {
      params.set('managerId', managerId);
    }
    if (control) {
      params.set('control', control);
    }
    return `/orders?${params.toString()}`;
  }

  private controlCardOrderStatus(example: ManagerControlConcreteItem): string {
    const explicitStatus = this.normalizeOrderListStatus(example.status);
    if (explicitStatus) {
      return explicitStatus;
    }
    const targetStatus = this.normalizeOrderListStatus(this.urlParam(example.targetUrl, 'status'));
    return targetStatus || 'Все';
  }

  private normalizeOrderListStatus(status: string | null | undefined): string {
    const normalized = (status ?? '').trim();
    return ORDER_LIST_STATUSES.has(normalized) ? normalized : '';
  }

  private isOrderEntityType(type: string | null | undefined): boolean {
    return type === 'ORDER'
      || type === 'WORKER_ORDER_NEW'
      || type === 'WORKER_ORDER_CORRECT';
  }

  private isPositiveNumber(value: number | null | undefined): value is number {
    return typeof value === 'number' && Number.isFinite(value) && value > 0;
  }

  private urlParam(value: string | null | undefined, name: string): string {
    const raw = (value ?? '').trim();
    if (!raw) {
      return '';
    }
    try {
      return new URL(raw, 'http://localhost').searchParams.get(name)?.trim() ?? '';
    } catch {
      return '';
    }
  }

  managerActionNote(example: ManagerControlConcreteItem): string {
    const parts: string[] = [];
    if (example.actionType) {
      parts.push(this.itemStatusLabel(example.itemStatus || 'OPEN'));
    }
    if (example.followUpAt && example.itemStatus && example.itemStatus !== 'OPEN') {
      parts.push(`повтор ${new Date(example.followUpAt).toLocaleString('ru-RU', { day: '2-digit', month: '2-digit', hour: '2-digit', minute: '2-digit' })}`);
    }
    const workerNotification = this.workerNotificationNote(example);
    if (workerNotification) {
      parts.push(workerNotification);
    }
    if (example.comment) {
      parts.push(example.comment);
    }
    return parts.join(' · ');
  }

  workerNotificationNote(example: ManagerControlConcreteItem): string {
    if (!this.canRequestWorkerTask(example)) {
      return '';
    }
    if (this.isWorkerExplanationAccepted(example)) {
      return `ответ специалиста получен ${this.shortDateTime(example.workerExplanationAt!)}`;
    }
    if (example.type === 'RISK' && example.workerExplanationAt) {
      return `ответ получен ${this.shortDateTime(example.workerExplanationAt)}, но ещё не принят`;
    }
    if (!this.workerRequiresExplanation(example) && example.workerNotificationSentAt) {
      return `напоминание отправлено ${this.shortDateTime(example.workerNotificationSentAt)}, повтор завтра`;
    }
    if (example.workerNotificationAcceptedAt) {
      return `специалист принял ${this.shortDateTime(example.workerNotificationAcceptedAt)}, ждем пояснение`;
    }
    if (example.workerNotificationSentAt) {
      return `запрос отправлен в группу ${this.shortDateTime(example.workerNotificationSentAt)}, ждем ответ`;
    }
    if (example.workerNotificationAttemptedAt) {
      const reason = (example.workerNotificationFailureReason ?? '').trim();
      return reason ? `запрос не доставлен: ${reason}` : 'запрос не доставлен';
    }
    return '';
  }

  workerNotificationBadgeLabel(example: ManagerControlConcreteItem): string {
    if (!this.canRequestWorkerTask(example)) {
      return '';
    }
    if (this.isWorkerExplanationAccepted(example)) {
      return 'Ответ принят';
    }
    if (this.isWorkerExplanationOverdue(example)) {
      return 'Ответ просрочен';
    }
    if (example.type === 'RISK' && example.workerExplanationAt) {
      return 'Нужно уточнить ответ';
    }
    if (!this.workerRequiresExplanation(example) && example.workerNotificationSentAt) {
      return 'Напомнили';
    }
    if (this.isWorkerWaitingForExplanation(example)) {
      return 'Ждём ответ';
    }
    if (example.workerNotificationAttemptedAt) {
      const reason = (example.workerNotificationFailureReason ?? '').trim();
      return reason.includes('не привязан') ? 'Группа не привязана' : 'Не доставлено';
    }
    return 'Не отправлен';
  }

  workerNotificationBadgeClass(example: ManagerControlConcreteItem): string {
    if (this.isWorkerExplanationAccepted(example)) {
      return 'accepted';
    }
    if (this.isWorkerExplanationOverdue(example)) {
      return 'overdue';
    }
    if (this.isWorkerWaitingForExplanation(example)) {
      return 'pending';
    }
    if (example.workerNotificationAcceptedAt) {
      return 'sent';
    }
    if (example.workerNotificationSentAt) {
      return 'sent';
    }
    if (example.workerNotificationAttemptedAt) {
      return 'failed';
    }
    return 'idle';
  }

  workerNotificationTitle(example: ManagerControlConcreteItem): string {
    if (this.isWorkerExplanationOverdue(example)) {
      return `${this.workerNotificationNote(example)}. Ответ не получен в течение 3 часов`;
    }
    return this.workerNotificationNote(example) || 'Запрос в группу еще не отправлялся';
  }

  isWorkerNotificationFailed(example: ManagerControlConcreteItem): boolean {
    return this.canRequestWorkerTask(example)
      && !!example.workerNotificationAttemptedAt
      && !example.workerNotificationSentAt
      && !example.workerExplanationAt;
  }

  isWorkerWaitingForExplanation(example: ManagerControlConcreteItem): boolean {
    return this.canRequestWorkerTask(example)
      && !!example.workerNotificationSentAt
      && this.workerRequiresExplanation(example)
      && (example.type === 'RISK'
        ? !example.workerNotificationAcceptedAt
        : !example.workerExplanationAt);
  }

  isWorkerExplanationAccepted(example: ManagerControlConcreteItem): boolean {
    if (example.type === 'RISK') {
      return !!example.workerExplanationAt && !!example.workerNotificationAcceptedAt;
    }
    return !!example.workerExplanationAt;
  }

  isWorkerExplanationOverdue(example: ManagerControlConcreteItem): boolean {
    this.clock();
    if (!this.isWorkerWaitingForExplanation(example) || !example.workerNotificationSentAt) {
      return false;
    }
    const sentAt = Date.parse(example.workerNotificationSentAt);
    return Number.isFinite(sentAt) && Date.now() - sentAt >= 3 * 60 * 60 * 1000;
  }

  riskExplanationRequested(example: ManagerControlConcreteItem): boolean {
    return example.riskResolutionAction === 'EXPLANATION_REQUESTED'
      || example.riskResolutionAction === 'WORKER_WARNED'
      || this.isWorkerWaitingForExplanation(example)
      || !!example.workerExplanationAt;
  }

  riskExplanationButtonLabel(example: ManagerControlConcreteItem): string {
    if (this.isWorkerExplanationAccepted(example)) {
      return 'Ответ принят';
    }
    if (example.workerExplanation) {
      return 'Нужно уточнить ответ';
    }
    return example.workerNotificationAcceptedAt ? 'Принято, нужен комментарий' : 'Ждем пояснение';
  }

  riskExplanationButtonIcon(example: ManagerControlConcreteItem): string {
    if (this.isWorkerExplanationAccepted(example)) {
      return 'mark_chat_read';
    }
    if (example.workerExplanation) {
      return 'rate_review';
    }
    return example.workerNotificationAcceptedAt ? 'edit_note' : 'hourglass_top';
  }

  isManualWorkerRequest(example: ManagerControlConcreteItem): boolean {
    return this.canRequestWorkerTask(example)
      && example.actionType === 'ACTION_TAKEN'
      && /вручн/i.test(example.comment ?? '');
  }

  detailExamplePrimaryUrl(example: ManagerControlConcreteItem, fallbackUrl?: string | null): string {
    if (example.type === 'COMMON_INVOICE') {
      return this.commonInvoiceOrdersUrl(example);
    }
    return example.targetUrl || fallbackUrl || '#';
  }

  detailItemTargetUrl(item: ManagerControlItemDetail): string {
    if (item.reasonCode === 'COMMON_INVOICES') {
      const firstInvoice = item.examples.find((example) => example.type === 'COMMON_INVOICE');
      if (firstInvoice) {
        return this.commonInvoiceDetailUrl(firstInvoice, item.targetUrl);
      }
    }
    return item.targetUrl || '#';
  }

  detailItemTargetLabel(item: ManagerControlItemDetail): string {
    if (item.reasonCode === 'COMMON_INVOICES') {
      return 'Открыть первый счет';
    }
    return 'Открыть раздел';
  }

  commonInvoiceOrdersUrl(example: ManagerControlConcreteItem): string {
    const keyword = this.commonInvoiceSearchKeyword(example);
    const params = new URLSearchParams({
      section: 'orders',
      status: 'Все',
      keyword,
      pageNumber: '0',
      pageSize: '10',
      sortDirection: 'desc'
    });
    return `/orders?${params.toString()}`;
  }

  private specialistNameFromText(value: string | null | undefined): string {
    const text = (value ?? '').replace(/\s+/g, ' ').trim();
    if (!text) {
      return '';
    }
    const parts = text.includes('·')
      ? text.split('·')
      : text.split(/\s[-–—]\s/);
    return parts
      .map((part) => part.trim())
      .find((part) => this.isSpecialistNameCandidate(part)) ?? '';
  }

  private isSpecialistNameCandidate(value: string): boolean {
    const candidate = value.replace(/^(специалист|работник)\s*[:\-]\s*/i, '').trim();
    if (!candidate || candidate === '-') {
      return false;
    }
    const lower = candidate.toLowerCase();
    if (/^(new|warning|planned|open|closed)$/i.test(candidate)) {
      return false;
    }
    if (/^(новый|новые|коррекция|плохие|выгул|публикация|восстановление|на проверке|в проверку|отключен|отключён|общий счет|общий счёт)$/i.test(candidate)) {
      return false;
    }
    return !(
      lower.includes('общий счет')
      || lower.includes('общий счёт')
      || lower.startsWith('план ')
      || lower.startsWith('заказ ')
      || lower.startsWith('статус ')
      || lower.startsWith('сумма ')
      || lower.includes(' без изменений ')
      || lower.includes('ждет клиента')
      || lower.includes('ждёт клиента')
      || lower.includes(' руб')
      || lower.includes(' дн')
      || lower.includes('объект:')
      || lower.includes('действие:')
      || lower.includes('риск:')
      || lower.includes('review_')
      || lower.includes('manual_')
    );
  }

  commonInvoiceDetailUrl(example: ManagerControlConcreteItem, fallbackUrl?: string | null): string {
    const invoiceId = example.entityId ?? this.commonInvoiceIdFromUrl(example.targetUrl) ?? this.commonInvoiceIdFromUrl(fallbackUrl);
    if (invoiceId) {
      return `/admin/common-billing?invoiceId=${invoiceId}`;
    }
    return example.targetUrl || fallbackUrl || '/admin/common-billing';
  }

  shortDateTime(value: string): string {
    return new Date(value).toLocaleString('ru-RU', {
      day: '2-digit',
      month: '2-digit',
      hour: '2-digit',
      minute: '2-digit'
    });
  }

  private amount(value?: number | null): string {
    return new Intl.NumberFormat('ru-RU').format(value || 0);
  }

  private percent(value?: number | null): string {
    return `${this.decimal(value ?? 0)}%`;
  }

  private decimal(value?: number | null): string {
    return new Intl.NumberFormat('ru-RU', {
      minimumFractionDigits: 0,
      maximumFractionDigits: 1
    }).format(value ?? 0);
  }

  isWaitingForClientExample(example: ManagerControlConcreteItem): boolean {
    const text = `${example.subtitle ?? ''} ${example.reason ?? ''}`.toLowerCase();
    return text.includes('ждет клиента') || text.includes('ждёт клиента');
  }

  exampleIcon(example: ManagerControlConcreteItem): string {
    switch (example.type) {
      case 'RISK':
        return 'warning';
      case 'COMMON_INVOICE':
      case 'COMMON_INVOICE_AUTOMATION':
        return 'receipt_long';
      case 'AUTOMATION_FAILURE':
        return 'sync_problem';
      case 'CLIENT_CHAT_UNANSWERED':
        return 'mark_chat_unread';
      case 'BAD_REVIEW_TASK':
        return 'thumb_down';
      case 'RECOVERY_TASK':
        return 'restore';
      case 'PUBLISH_REVIEW':
        return 'rate_review';
      case 'PUBLICATION_DATE_REVIEW':
        return 'event_busy';
      case 'NAGUL_REVIEW':
        return 'directions_walk';
      case 'WORKER_ORDER_NEW':
        return 'fiber_new';
      case 'WORKER_ORDER_CORRECT':
        return 'edit_note';
      default:
        return 'inventory_2';
    }
  }

  private commonInvoiceSearchKeyword(example: ManagerControlConcreteItem): string {
    const title = (example.title ?? '').trim();
    const subtitle = (example.subtitle ?? '').trim();
    const cleanedTitle = title
      .replace(/\s+-\s+общий счет(\s+-\s+общий счет)?\s*$/i, '')
      .trim();
    if (cleanedTitle) {
      return cleanedTitle;
    }
    const subtitleName = subtitle.split('·')[0]?.trim();
    return subtitleName || title || `ОС${example.entityId ?? ''}`;
  }

  private commonInvoiceIdFromUrl(value?: string | null): number | null {
    const raw = (value ?? '').trim();
    if (!raw) {
      return null;
    }
    const match = raw.match(/[?&]invoiceId=(\d+)/i);
    return match ? Number(match[1]) : null;
  }

  private reloadCurrentDetails(): void {
    const currentDetail = this.detail();
    if (!currentDetail) {
      return;
    }
    this.loadDetails(currentDetail.managerId);
  }

  private patchDetailConcreteItem(previous: ManagerControlConcreteItem, updated: ManagerControlConcreteItem): ManagerControlConcreteItem {
    const itemId = updated.controlEntityId ?? previous.controlEntityId;
    const merged: ManagerControlConcreteItem = {
      ...previous,
      ...updated,
      controlEntityId: itemId,
      contactText: updated.contactText ?? previous.contactText
    };
    if (!itemId) {
      return merged;
    }
    this.detail.update((detail) => {
      if (!detail) {
        return detail;
      }
      return {
        ...detail,
        items: detail.items.map((item) => ({
          ...item,
          examples: item.examples.map((example) =>
            example.controlEntityId === itemId ? { ...example, ...merged } : example
          )
        }))
      };
    });
    this.detailConcreteComments.update((comments) => ({
      ...comments,
      [itemId]: merged.comment ?? ''
    }));
    this.observeDelivery(merged);
    return merged;
  }

  private shouldHideConcreteItemAfterAction(example: ManagerControlConcreteItem): boolean {
    if (this.isUnansweredClientMessage(example)) {
      return shouldHideClientChatUnansweredAfterAction(example);
    }
    if (this.isClientChatAudit(example)) {
      return example.itemStatus === 'RESOLVED';
    }
    return !!example.itemStatus
      && example.itemStatus !== 'OPEN'
      && (!!example.followUpAt || example.itemStatus === 'RESOLVED');
  }

  private clientMessageOutcomeText(example: ManagerControlConcreteItem): string {
    if (example.itemStatus === 'RESOLVED') return 'Карточка закрыта';
    if (example.followUpAt) return `Повторная проверка: ${this.shortDateTime(example.followUpAt)}`;
    return 'Карточка остаётся на контроле';
  }

  private removeConcreteItemFromDetail(example: ManagerControlConcreteItem): void {
    const itemId = example.controlEntityId;
    if (!itemId) {
      return;
    }
    this.detail.update((detail) => {
      if (!detail) {
        return detail;
      }
      return {
        ...detail,
        items: detail.items.map((item) => {
          const examples = item.examples.filter((candidate) => candidate.controlEntityId !== itemId);
          const removed = item.examples.length - examples.length;
          return removed > 0
            ? {
                ...item,
                count: Math.max(0, item.count - removed),
                examples,
                hiddenExampleCount: Math.max(0, item.hiddenExampleCount - removed)
              }
            : item;
        })
      };
    });
  }

  private showConcreteActionToast(
    example: ManagerControlConcreteItem,
    actionType: ManagerControlActionType,
    options: { manualWorkerNotification?: boolean } = {}
  ): void {
    if (this.isUnansweredClientMessage(example) && actionType === 'ACKNOWLEDGED') {
      this.toast.success('DeepSeek подтвердил', 'Сообщение действительно не требует ответа');
      return;
    }
    if (this.isUnansweredClientMessage(example) && actionType === 'DEFERRED') {
      this.toast.info('Карточка остаётся открытой', 'Она исчезнет только после подтвержденного ответа клиенту');
      return;
    }
    if (example.type === 'COMMON_INVOICE' && example.itemStatus === 'RESOLVED') {
      this.toast.success('Карточка закрыта', 'Общий счёт больше не требует внимания');
      return;
    }
    if (actionType === 'ACTION_TAKEN' && this.canRequestWorkerTask(example)) {
      if (example.workerNotificationSentAt) {
        if (!this.workerRequiresExplanation(example)) {
          this.toast.success('Напоминание отправлено', 'Карточка скрыта до завтрашней проверки');
          return;
        }
        if (example.workerExplanationAt) {
          this.toast.success('Под контролем', 'Карточка скрыта до повторной проверки');
          return;
        }
        this.toast.success('Запрос отправлен', 'Сообщение ушло в группу специалиста, ждем пояснение');
        return;
      }
      if (example.workerNotificationAttemptedAt) {
        const reason = example.workerNotificationFailureReason?.trim() || 'Telegram не принял сообщение в группу';
        this.toast.error('Запрос не доставлен', reason);
        return;
      }
    }
    this.toast.success('Карточка обновлена', this.actionToast(actionType));
  }

  private updateRiskIncident(
    example: ManagerControlConcreteItem,
    action: WorkerRiskResolutionAction,
    penaltyPoints?: number
  ): void {
    const incidentId = example.entityId;
    const itemId = example.controlEntityId;
    if (!itemId) {
      this.toast.error('Карточка еще синхронизируется', 'Подождите пару секунд: карточка подготавливается автоматически.');
      return;
    }
    if (!incidentId || this.isConcreteUpdating(itemId)) {
      return;
    }
    const comment = this.detailConcreteComment(itemId).trim();
    if (this.riskResolutionRequiresComment(example, action) && !comment) {
      this.toast.error('Нужен комментарий', 'Напишите комментарий по карточке или запросите пояснение специалиста');
      return;
    }
    this.updatingConcreteItemIds.update((ids) => new Set(ids).add(itemId));
    this.managerApi.setWorkerRiskIncidentResolution(incidentId, action, penaltyPoints, comment || null).subscribe({
      next: (incident) => {
        if (shouldImmediatelyCloseRiskControlCard(
          this.auth.hasAnyRealmRole(['ADMIN', 'OWNER']),
          action,
          incident.status
        )) {
          this.closeResolvedRiskControlCard(example, incident, action, comment);
          return;
        }
        this.updatingConcreteItemIds.update((ids) => {
          const next = new Set(ids);
          next.delete(itemId);
          return next;
        });
        const merged = this.patchDetailConcreteItem(example, this.riskConcretePatch(example, incident));
        this.toast.success(this.riskActionToast(action));
        if (incident.status !== 'OPEN') {
          this.removeConcreteItemFromDetail(merged);
        }
        this.load({ silent: true });
      },
      error: (err) => {
        this.updatingConcreteItemIds.update((ids) => {
          const next = new Set(ids);
          next.delete(itemId);
          return next;
        });
        this.toast.error('Статус риска не изменен', apiErrorMessage(err, 'Не удалось обновить риск'));
      }
    });
  }

  private closeResolvedRiskControlCard(
    example: ManagerControlConcreteItem,
    incident: WorkerRiskIncident,
    action: WorkerRiskResolutionAction,
    comment: string
  ): void {
    const itemId = example.controlEntityId;
    if (!itemId) {
      return;
    }
    const closeComment = comment || 'Проверено администратором/владельцем';
    this.api.actionConcreteItem(itemId, {
      actionType: 'RESOLVED',
      comment: closeComment,
      manualWorkerNotification: null
    }).subscribe({
      next: (closed) => {
        this.updatingConcreteItemIds.update((ids) => {
          const next = new Set(ids);
          next.delete(itemId);
          return next;
        });
        const riskPatch = this.riskConcretePatch(example, incident);
        const merged = this.patchDetailConcreteItem(example, { ...riskPatch, ...closed });
        this.toast.success(this.riskActionToast(action), 'Карточка контроля закрыта');
        this.removeConcreteItemFromDetail(merged);
        this.load({ silent: true, sync: true });
      },
      error: (err) => {
        this.updatingConcreteItemIds.update((ids) => {
          const next = new Set(ids);
          next.delete(itemId);
          return next;
        });
        const merged = this.patchDetailConcreteItem(example, this.riskConcretePatch(example, incident));
        this.removeConcreteItemFromDetail(merged);
        this.toast.error(
          'Риск закрыт, карточка синхронизируется',
          apiErrorMessage(err, 'Не удалось сразу закрыть карточку контроля')
        );
        const managerId = this.detail()?.managerId;
        if (managerId) {
          this.syncDetails(managerId);
        }
      }
    });
  }

  canAdminQuickResolveRisk(example: ManagerControlConcreteItem): boolean {
    return example.type === 'RISK' && this.auth.hasAnyRealmRole(['ADMIN', 'OWNER']);
  }

  private riskResolutionRequiresComment(
    example: ManagerControlConcreteItem,
    action: WorkerRiskResolutionAction
  ): boolean {
    return example.type === 'RISK'
      && (action === 'VERIFIED' || action === 'FALSE_POSITIVE')
      && !this.auth.hasAnyRealmRole(['ADMIN', 'OWNER'])
      && !example.workerExplanationAt;
  }

  private riskConcretePatch(
    example: ManagerControlConcreteItem,
    incident: WorkerRiskIncident
  ): ManagerControlConcreteItem {
    return {
      ...example,
      status: incident.level,
      reason: incident.details || incident.message || example.reason,
      riskResolutionAction: incident.resolutionAction ?? null,
      workerExplanation: incident.workerExplanation ?? null,
      workerExplanationAt: incident.workerExplanationAt ?? null,
      penaltyPoints: incident.penaltyPoints,
      rollbackStatus: incident.rollbackStatus ?? null,
      rollbackMessage: incident.rollbackMessage ?? null,
      canRollback: incident.canRollback,
      itemStatus: incident.status === 'OPEN' ? 'OPEN' : 'RESOLVED',
      actionType: incident.status === 'OPEN' ? 'ACTION_TAKEN' : 'RESOLVED',
      resolvedAt: incident.resolvedAt ?? example.resolvedAt
    };
  }

  private riskActionToast(action: WorkerRiskResolutionAction): string {
    switch (action) {
      case 'FALSE_POSITIVE':
        return 'Инцидент проигнорирован';
      case 'EXPLANATION_REQUESTED':
      case 'WORKER_WARNED':
        return 'Разъяснение запрошено';
      case 'VIOLATION_CONFIRMED':
        return 'Нарушение зафиксировано';
      default:
        return 'Инцидент проверен';
    }
  }

  updateDetailComment(itemId: number, comment: string): void {
    this.detailComments.update((comments) => ({ ...comments, [itemId]: comment }));
  }

  detailComment(itemId: number): string {
    return this.detailComments()[itemId] ?? '';
  }

  updateConcreteComment(itemId: number | null | undefined, comment: string): void {
    if (!itemId) {
      return;
    }
    this.detailConcreteComments.update((comments) => ({ ...comments, [itemId]: comment }));
  }

  detailConcreteComment(itemId: number | null | undefined): string {
    return itemId ? this.detailConcreteComments()[itemId] ?? '' : '';
  }

  isItemUpdating(itemId: number | null | undefined): boolean {
    return !!itemId && this.updatingItemIds().has(itemId);
  }

  isConcreteUpdating(itemId: number | null | undefined): boolean {
    return !!itemId && this.updatingConcreteItemIds().has(itemId);
  }

  canAct(item: { itemId?: number | null; itemStatus?: ManagerControlItemStatus | null; group?: string }): boolean {
    return !!item.itemId && item.group === 'ACTION' && item.itemStatus === 'OPEN';
  }

  itemStatusLabel(status: ManagerControlItemStatus | null | undefined): string {
    switch (status) {
      case 'ACKNOWLEDGED':
        return 'проверено';
      case 'ACTION_TAKEN':
        return 'в работе';
      case 'DEFERRED':
        return 'отложено';
      case 'RESOLVED':
        return 'закрыто';
      case 'OPEN':
        return 'открыто';
      default:
        return '';
    }
  }

  itemStatusClass(status: ManagerControlItemStatus | null | undefined): string {
    return status ? status.toLowerCase().replace('_', '-') : 'open';
  }

  itemActionClass(actionType: ManagerControlActionType | null | undefined): string {
    return actionType ? `action-${actionType.toLowerCase().replace('_', '-')}` : '';
  }

  severityLabel(severity: string | null | undefined): string {
    switch (severity) {
      case 'CRITICAL':
        return 'Критично';
      case 'WARNING':
        return 'Внимание';
      default:
        return 'Инфо';
    }
  }

  groupLabel(group: string | null | undefined): string {
    return group === 'ACTION' ? 'К действию' : 'Нагрузка';
  }

  stageLabel(stage: 'MORNING_DONE' | 'FINAL_CHECK'): string {
    switch (stage) {
      case 'MORNING_DONE':
        return 'Контроль принят в работу';
      default:
        return 'Контрольная проверка отмечена';
    }
  }

  stageDone(field: keyof Pick<ManagerControlManagerDetail, 'morningStartedAt' | 'morningCompletedAt' | 'dayCheckedAt' | 'finalCheckedAt'>): boolean {
    return !!this.detail()?.[field];
  }

  eventLabel(event: ManagerControlEvent): string {
    switch (event.eventType) {
      case 'CONTROL_CREATED':
        return 'Контроль создан';
      case 'CONTROL_ACCEPTED':
        return 'Контроль принят';
      case 'ITEM_CREATED':
        return 'Пункт добавлен';
      case 'ITEM_ACTION':
        return 'Действие по пункту';
      case 'ITEM_RESOLVED':
        return 'Пункт закрыт';
      case 'CONTROL_STATUS_CHANGED':
        return 'Статус изменен';
      case 'STAGE_MARKED':
        return 'Этап отмечен';
      case 'CLOSE_ATTEMPT_BLOCKED':
        return 'Закрытие заблокировано';
      case 'CONTROL_CLOSED':
        return 'Контроль закрыт';
      case 'CONTROL_REOPENED':
        return 'Контроль снова открыт';
      case 'QUALITY_RISK':
        return 'Риск качества';
      case 'TEST_NOTIFICATION':
        return 'Тестовое уведомление';
      default:
        return event.eventType;
    }
  }

  eventIcon(event: ManagerControlEvent): string {
    switch (event.eventType) {
      case 'CONTROL_CLOSED':
        return 'verified';
      case 'CONTROL_REOPENED':
        return 'restart_alt';
      case 'CLOSE_ATTEMPT_BLOCKED':
      case 'QUALITY_RISK':
        return 'warning';
      case 'TEST_NOTIFICATION':
        return 'notifications';
      case 'STAGE_MARKED':
        return 'flag';
      default:
        return 'history';
    }
  }

  private actionToast(actionType: ManagerControlActionType): string {
    switch (actionType) {
      case 'ACTION_TAKEN':
        return 'Действие зафиксировано';
      case 'DEFERRED':
        return 'Пункт отложен для контроля';
      case 'RESOLVED':
        return 'Пункт закрыт';
      default:
        return 'Пункт отмечен проверенным';
    }
  }

  trackManager(_: number, manager: ManagerControlManager): number {
    return manager.managerId;
  }

  trackProblem(_: number, problem: ManagerControlProblem): string {
    return problem.code;
  }

  trackSection(_: number, section: ManagerControlSection): string {
    return section.code;
  }

  trackOverdueStatus(_: number, overdue: ManagerControlOverdueStatus): string {
    return overdue.status;
  }

  trackDetailItem(_: number, item: ManagerControlItemDetail): number {
    return item.itemId;
  }
}
