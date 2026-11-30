import { Component, EventEmitter, Input, OnDestroy, Output, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { IonModal } from '@ionic/angular';
import { manualPaymentReviewPresentation } from '@otziv/client-common/billing-payments';
import { firstValueFrom, Subscription } from 'rxjs';
import {
  PaymentAdministrationApi,
  type SpecialistPaymentReview
} from '../core/payment-administration.api';
import { MobileConfirmService } from '../shared/mobile-confirm.service';
import {
  formatBankMoment,
  formatBankMoney,
  reviewCanMarkAbsent,
  reviewCanReconcile,
  reviewCanRetry,
  reviewCanVerify
} from '../shared/bank-attention-actions';

type ReviewAction = 'received' | 'absent';

const COLLAPSED_REVIEWS = 3;

/** The checks the list of «Решить» shows: `all` while it loads, `null` when it could not be read. */
export type CoveredReviews = ReadonlySet<number> | 'all' | null;

/**
 * Manual payment checks in the app: the reconciliation window («Деньги поступили» / «Платежа нет») and the
 * actions on a check. The cards of «Решить» open the window; this block lists only the checks that list does
 * not show, so no open check is ever left without a place on the page.
 */
@Component({
  selector: 'app-specialist-payment-reviews',
  imports: [FormsModule, IonModal],
  templateUrl: './specialist-payment-reviews.component.html',
  styleUrl: './specialist-payment-reviews.component.scss'
})
export class SpecialistPaymentReviewsComponent implements OnDestroy {
  private readonly api = inject(PaymentAdministrationApi);
  private readonly confirm = inject(MobileConfirmService);
  private read?: Subscription;
  private destroyed = false;
  private readonly coveredReviews = signal<CoveredReviews>(null);

  @Input() set covered(value: CoveredReviews) {
    this.coveredReviews.set(value);
  }

  readonly reviews = signal<SpecialistPaymentReview[]>([]);
  @Output() readonly reviewsChanged = new EventEmitter<SpecialistPaymentReview[]>();
  @Output() readonly paymentChanged = new EventEmitter<void>();
  readonly loading = signal(false);
  readonly error = signal<string | null>(null);
  readonly busyId = signal<number | null>(null);
  readonly editing = signal<{ id: number; action: ReviewAction } | null>(null);
  /** Whose payment the window is about, as the card that opened it names it. */
  readonly editingLabel = signal('');
  readonly amount = signal('');
  readonly note = signal('');
  readonly statementChecked = signal(false);
  readonly formError = signal<string | null>(null);
  /** The block stays short on the phone so the journal below remains reachable; problems come first. */
  readonly expanded = signal(false);
  readonly ordered = computed(() => {
    const covered = this.coveredReviews();
    if (covered === 'all') return [];
    const listed = covered ? this.reviews().filter(review => !covered.has(review.id)) : this.reviews();
    return [...listed].sort((left, right) =>
      Number(this.needsDecision(right)) - Number(this.needsDecision(left)));
  });
  readonly visible = computed(() => this.expanded() ? this.ordered() : this.ordered().slice(0, COLLAPSED_REVIEWS));
  /** The check in the window: found among all open checks, also those «Решить» lists. */
  readonly editingReview = computed(() => {
    const editing = this.editing();
    return editing ? this.reviews().find(review => review.id === editing.id) ?? null : null;
  });
  readonly hiddenCount = computed(() => Math.max(0, this.ordered().length - this.visible().length));

  constructor() { this.load(); }

  ngOnDestroy(): void {
    this.destroyed = true;
    this.read?.unsubscribe();
  }

  toggleExpanded(): void {
    this.expanded.update(value => !value);
  }

  needsDecision(review: SpecialistPaymentReview): boolean {
    return review.status === 'DISPUTED' || review.status === 'NEEDS_ATTENTION';
  }

  load(): void {
    if (this.destroyed) return;
    this.read?.unsubscribe();
    this.loading.set(true);
    this.error.set(null);
    this.read = this.api.getSpecialistPaymentReviews().subscribe({
      next: reviews => {
        this.reviews.set(reviews ?? []);
        this.reviewsChanged.emit(reviews ?? []);
        this.loading.set(false);
      },
      error: error => {
        this.error.set(this.errorMessage(error, 'Не удалось загрузить ручные оплаты на контроле.'));
        this.loading.set(false);
      }
    });
  }

  statusLabel(review: SpecialistPaymentReview): string {
    return manualPaymentReviewPresentation(review).title;
  }

  canRetry(review: SpecialistPaymentReview): boolean {
    return reviewCanRetry(review);
  }

  canVerify(review: SpecialistPaymentReview): boolean {
    return reviewCanVerify(review);
  }

  canMarkAbsent(review: SpecialistPaymentReview): boolean {
    return reviewCanMarkAbsent(review);
  }

  canReconcile(review: SpecialistPaymentReview): boolean {
    return reviewCanReconcile(review);
  }

  money(kopecks: number): string {
    return formatBankMoney(kopecks);
  }

  date(value: string | null): string {
    return value ? formatBankMoment(value) : 'нет';
  }

  /** Opens the reconciliation window for a check; `label` names the payment as the card of «Решить» does. */
  open(review: SpecialistPaymentReview, action: ReviewAction, label = ''): void {
    if (this.busyId() !== null) return;
    if (action === 'received' ? !reviewCanVerify(review) : !reviewCanMarkAbsent(review)) return;
    this.editing.set({ id: review.id, action });
    this.editingLabel.set(label.trim());
    this.amount.set('');
    this.note.set('');
    this.statementChecked.set(false);
    this.formError.set(null);
  }

  close(): void {
    if (this.busyId() !== null || !this.editing()) return;
    this.editing.set(null);
    this.formError.set(null);
  }

  async submit(review: SpecialistPaymentReview): Promise<void> {
    const editing = this.editing();
    if (!editing || editing.id !== review.id || this.busyId() !== null) return;
    const note = this.note().trim();
    if (!this.statementChecked() || !note || note.length > 500) {
      this.formError.set('Проверьте выписку получателя и укажите основание сверки (до 500 символов).');
      return;
    }
    let receivedAmountKopecks: number | null = null;
    if (editing.action === 'received') {
      receivedAmountKopecks = this.parseMoney(this.amount());
      if (receivedAmountKopecks !== review.amountKopecks) {
        this.formError.set(`Введите точную сумму поступления: ${this.money(review.amountKopecks)}.`);
        return;
      }
    }
    const confirmed = await this.confirm.confirm({
      title: editing.action === 'received' ? 'Подтвердить поступление' : 'Зарегистрировать отсутствие платежа',
      message: editing.action === 'received'
        ? `Выписка получателя подтверждает ${this.money(review.amountKopecks)} по заказу №${review.orderId}? Будет сохранён результат сверки.`
        : `По выписке получателя перевод ${this.money(review.amountKopecks)} по заказу №${review.orderId} не поступил? ${review.creditedAt ? 'Будет зарегистрировано возражение. Отметка оплаты не отменяется автоматически.' : 'Проверка будет закрыта без зачисления.'}`,
      confirmText: 'Сохранить сверку',
      danger: editing.action === 'absent'
    });
    if (!confirmed || this.destroyed) return;
    const request = editing.action === 'received'
      ? this.api.verifySpecialistPaymentReceived(review.id, {
        recipientStatementChecked: true, paymentReceived: true,
        receivedAmountKopecks: receivedAmountKopecks!, note
      })
      : this.api.markSpecialistPaymentAbsent(review.id, {
        recipientStatementChecked: true, paymentAbsent: true, note
      });
    await this.run(review.id, request, true);
  }

  async retry(review: SpecialistPaymentReview): Promise<void> {
    if (!this.canRetry(review) || this.busyId() !== null) return;
    await this.run(review.id, this.api.retrySpecialistPaymentNotification(review.id));
  }

  async reconcile(review: SpecialistPaymentReview): Promise<void> {
    if (!reviewCanReconcile(review) || this.busyId() !== null) return;
    await this.run(review.id, this.api.reconcileSpecialistPaymentReview(review.id));
  }

  private async run(
    id: number,
    request: ReturnType<PaymentAdministrationApi['reconcileSpecialistPaymentReview']>,
    closeForm = false
  ): Promise<void> {
    this.busyId.set(id);
    this.error.set(null);
    this.formError.set(null);
    try {
      await firstValueFrom(request);
      if (closeForm) this.editing.set(null);
      this.paymentChanged.emit();
      this.load();
    } catch (error) {
      const message = this.errorMessage(error, 'Не удалось завершить проверку. Обновите список и проверьте состояние платежа.');
      if (closeForm) this.formError.set(message);
      else this.error.set(message);
    } finally {
      this.busyId.set(null);
    }
  }

  private parseMoney(value: string): number | null {
    const normalized = value.replace(/\s/g, '').replace(',', '.');
    if (!/^\d+(?:\.\d{1,2})?$/.test(normalized)) return null;
    const [rubles, kopecks = ''] = normalized.split('.');
    const result = Number(rubles) * 100 + Number(kopecks.padEnd(2, '0'));
    return Number.isSafeInteger(result) && result > 0 ? result : null;
  }

  private errorMessage(error: unknown, fallback: string): string {
    if (error && typeof error === 'object' && 'error' in error) {
      const payload = error.error;
      if (payload && typeof payload === 'object') {
        for (const key of ['detail', 'message', 'error']) {
          const detail = (payload as Record<string, unknown>)[key];
          if (typeof detail === 'string' && detail.trim()) return detail;
        }
      }
    }
    return fallback;
  }
}
