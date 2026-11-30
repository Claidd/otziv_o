import { DOCUMENT } from '@angular/common';
import {
  Component, ElementRef, EventEmitter, HostListener, Input, OnDestroy, Output, ViewChild, computed, inject, signal
} from '@angular/core';
import { FormsModule } from '@angular/forms';
import { manualPaymentReviewPresentation } from '@otziv/client-common/billing-payments';
import { Subscription } from 'rxjs';
import {
  PaymentsApi,
  type SpecialistPaymentReview
} from '../../../core/payments.api';
import { apiErrorDetail } from '../../../shared/api-error-message';
import {
  formatBankMoment,
  formatBankMoney,
  reviewCanMarkAbsent,
  reviewCanReconcile,
  reviewCanRetry,
  reviewCanVerify
} from './bank-attention-actions';

export type ReviewAction = 'received' | 'absent';

/** Which checks the list of «Решить» already shows: every one while it loads, none when it failed. */
export type CoveredReviews = ReadonlySet<number> | 'all' | null;

/**
 * Manual payment checks: the reconciliation window («Деньги поступили» / «Платежа нет») and the actions on a
 * check. The cards of «Решить» open the window; this component lists only the checks that list does not show,
 * so no open check is ever left without a place on the page.
 */
@Component({
  selector: 'app-specialist-payment-reviews',
  imports: [FormsModule],
  templateUrl: './specialist-payment-reviews.component.html',
  styleUrls: ['./specialist-payment-reviews.component.scss', './specialist-review-dialog.scss']
})
export class SpecialistPaymentReviewsComponent implements OnDestroy {
  private readonly api = inject(PaymentsApi);
  private readonly domDocument = inject(DOCUMENT);
  private read?: Subscription;
  private destroyed = false;
  private trigger: HTMLElement | null = null;
  private readonly coveredReviews = signal<CoveredReviews>(null);

  private dialog?: ElementRef<HTMLElement>;

  /** The window appears a render after `open`: its first field takes the focus as soon as it exists. */
  @ViewChild('reviewDialog')
  set dialogElement(element: ElementRef<HTMLElement> | undefined) {
    this.dialog = element;
    if (!element) return;
    queueMicrotask(() => {
      const dialog = element.nativeElement;
      if (this.editing() && dialog.isConnected) {
        (dialog.querySelector<HTMLElement>('input[type="text"], textarea') ?? dialog).focus();
      }
    });
  }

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

  readonly visible = computed(() => {
    const covered = this.coveredReviews();
    if (covered === 'all') return [];
    return covered ? this.reviews().filter(review => !covered.has(review.id)) : this.reviews();
  });
  readonly editingReview = computed(() => {
    const editing = this.editing();
    return editing ? this.reviews().find(review => review.id === editing.id) ?? null : null;
  });

  constructor() { this.load(); }

  ngOnDestroy(): void {
    this.destroyed = true;
    this.read?.unsubscribe();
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
        this.error.set(apiErrorDetail(error, 'Не удалось загрузить ручные оплаты на контроле.'));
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

  formatMoney(kopecks: number): string {
    return formatBankMoney(kopecks);
  }

  formatDate(value: string | null | undefined): string {
    return value ? formatBankMoment(value) : 'нет';
  }

  /** Opens the reconciliation window for a check; `label` names the payment, `trigger` gets the focus back. */
  open(review: SpecialistPaymentReview, action: ReviewAction, label = '', trigger: HTMLElement | null = null): void {
    if (this.busyId() !== null) return;
    if (action === 'received' ? !reviewCanVerify(review) : !reviewCanMarkAbsent(review)) return;
    const active = this.domDocument.activeElement as HTMLElement | null;
    this.trigger = trigger ?? (active && active !== this.domDocument.body && typeof active.focus === 'function' ? active : null);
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
    const trigger = this.trigger;
    this.trigger = null;
    queueMicrotask(() => { if (trigger?.isConnected) trigger.focus(); });
  }

  @HostListener('document:keydown', ['$event'])
  onDialogKeydown(event: KeyboardEvent): void {
    if (!this.editing()) return;
    if (event.key === 'Escape') {
      event.preventDefault();
      this.close();
      return;
    }
    if (event.key !== 'Tab') return;
    const dialog = this.dialog?.nativeElement;
    if (!dialog) return;
    const focusable = Array.from(dialog.querySelectorAll<HTMLElement>(
      'button:not([disabled]), input:not([disabled]), textarea:not([disabled]), [tabindex]:not([tabindex="-1"])'
    ));
    if (!focusable.length) {
      event.preventDefault();
      dialog.focus();
      return;
    }
    const first = focusable[0];
    const last = focusable[focusable.length - 1];
    const active = this.domDocument.activeElement as HTMLElement | null;
    if (!active || !focusable.includes(active)) {
      event.preventDefault();
      (event.shiftKey ? last : first).focus();
    } else if (event.shiftKey && active === first) {
      event.preventDefault();
      last.focus();
    } else if (!event.shiftKey && active === last) {
      event.preventDefault();
      first.focus();
    }
  }

  submit(review: SpecialistPaymentReview): void {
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
        this.formError.set(`Введите точную сумму поступления: ${this.formatMoney(review.amountKopecks)}.`);
        return;
      }
    }
    const confirmation = editing.action === 'received'
      ? `Выписка получателя подтверждает поступление ${this.formatMoney(review.amountKopecks)} по заказу №${review.orderId}? Будет сохранён результат сверки.`
      : `По выписке получателя перевод ${this.formatMoney(review.amountKopecks)} по заказу №${review.orderId} не поступил? ${review.creditedAt ? 'Будет зарегистрировано возражение. Отметка оплаты не отменяется автоматически.' : 'Проверка будет закрыта без зачисления.'}`;
    if (!window.confirm(confirmation)) return;
    this.formError.set(null);
    const request = editing.action === 'received'
      ? this.api.verifySpecialistPaymentReceived(review.id, {
        recipientStatementChecked: true, paymentReceived: true,
        receivedAmountKopecks: receivedAmountKopecks!, note
      })
      : this.api.markSpecialistPaymentAbsent(review.id, {
        recipientStatementChecked: true, paymentAbsent: true, note
      });
    this.run(review.id, request, true);
  }

  retry(review: SpecialistPaymentReview): void {
    if (!this.canRetry(review) || this.busyId() !== null) return;
    this.run(review.id, this.api.retrySpecialistPaymentNotification(review.id));
  }

  reconcile(review: SpecialistPaymentReview): void {
    if (!this.canReconcile(review) || this.busyId() !== null) return;
    this.run(review.id, this.api.reconcileSpecialistPaymentReview(review.id));
  }

  private run(id: number, request: ReturnType<PaymentsApi['reconcileSpecialistPaymentReview']>, closeForm = false): void {
    this.busyId.set(id);
    this.error.set(null);
    request.subscribe({
      next: () => {
        this.busyId.set(null);
        if (closeForm) this.close();
        this.paymentChanged.emit();
        this.load();
      },
      error: error => {
        this.busyId.set(null);
        const message = apiErrorDetail(error, 'Не удалось завершить проверку. Обновите список и проверьте состояние платежа.');
        if (closeForm) this.formError.set(message);
        else this.error.set(message);
      }
    });
  }

  private parseMoney(value: string): number | null {
    const normalized = value.replace(/\s/g, '').replace(',', '.');
    if (!/^\d+(?:\.\d{1,2})?$/.test(normalized)) return null;
    const [rubles, kopecks = ''] = normalized.split('.');
    const result = Number(rubles) * 100 + Number(kopecks.padEnd(2, '0'));
    return Number.isSafeInteger(result) && result > 0 ? result : null;
  }
}
