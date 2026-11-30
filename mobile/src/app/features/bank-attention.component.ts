import { Component, EventEmitter, Input, OnDestroy, Output, computed, inject, signal } from '@angular/core';
import { Subscription } from 'rxjs';
import { PaymentAdministrationApi, type BankAttention, type BankAttentionItem } from '../core/payment-administration.api';
import { paymentReceiptLine, type PaymentReceiptLine } from '../shared/payment-receipt-line';
import {
  bankAttentionActions,
  bankAttentionGroupOf,
  bankAttentionGroups,
  bankAttentionHeadline,
  bankAttentionOverdue,
  bankAttentionRoute,
  bankAttentionWaiting,
  bankAutoConfirmWhen,
  formatBankMoment,
  pluralPayments,
  type BankAttentionAction,
  type BankAttentionActionKey,
  type BankAttentionGroupKey,
  type BankAttentionGuards
} from '../shared/bank-attention-actions';

const COLLAPSED_COUNT = 10;

export interface BankAttentionActionEvent {
  item: BankAttentionItem;
  key: BankAttentionActionKey;
}

/**
 * «Банк → Решить» in the app, as on the site: every payment matter waiting for a person, oldest first, with its
 * action buttons in the card, and below it the marked payments that confirm themselves. The page decides what a
 * button does; the rules of the cards are the site's own (`shared/bank-attention-actions.ts`).
 */
@Component({
  selector: 'app-bank-attention',
  templateUrl: './bank-attention.component.html',
  styleUrl: './bank-attention.component.scss'
})
export class BankAttentionComponent implements OnDestroy {
  private readonly api = inject(PaymentAdministrationApi);
  private read?: Subscription;
  private destroyed = false;

  /** The journal's guards; without them a card only leads to the journal. */
  @Input() guards: BankAttentionGuards | null = null;
  /** True while the page performs an action: the buttons wait. */
  @Input() busy = false;

  @Output() readonly action = new EventEmitter<BankAttentionActionEvent>();
  /** The list as last read, or null when it could not be read. */
  @Output() readonly loaded = new EventEmitter<BankAttention | null>();

  readonly items = signal<BankAttentionItem[]>([]);
  readonly autoConfirming = signal<BankAttentionItem[]>([]);
  readonly truncated = signal(false);
  readonly loading = signal(false);
  readonly error = signal<string | null>(null);
  readonly expanded = signal(false);
  readonly autoOpen = signal(false);
  readonly filter = signal<BankAttentionGroupKey>('all');
  private readonly now = signal(Date.now());

  readonly groups = computed(() => bankAttentionGroups(this.items()));
  readonly filtered = computed(() => {
    const filter = this.filter();
    return filter === 'all' ? this.items() : this.items().filter(item => bankAttentionGroupOf(item) === filter);
  });
  readonly visible = computed(() => this.expanded() ? this.filtered() : this.filtered().slice(0, COLLAPSED_COUNT));
  readonly hidden = computed(() => Math.max(0, this.filtered().length - COLLAPSED_COUNT));
  readonly autoCountLabel = computed(() => pluralPayments(this.autoConfirming().length));
  /** Rows the server gave a remark to (an undelivered notice, an unfinished mark): the block opens for them. */
  readonly autoNotes = computed(() => this.autoConfirming().filter(item => !!item.detail?.trim()).length);
  readonly nearestAuto = computed(() => {
    const first = this.autoConfirming().find(item => !!item.deadlineAt);
    return first ? bankAutoConfirmWhen(first.deadlineAt, this.now()) : '';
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
    this.read = this.api.getBankAttention().subscribe({
      next: response => {
        this.now.set(Date.now());
        this.items.set(response?.items ?? []);
        this.autoConfirming.set(response?.autoConfirming ?? []);
        this.truncated.set(response?.truncated === true);
        if (!this.groups().some(group => group.key === this.filter())) this.filter.set('all');
        if (this.autoNotes() > 0) this.autoOpen.set(true);
        this.loading.set(false);
        this.loaded.emit(response ?? null);
      },
      error: () => {
        this.error.set('Не удалось загрузить список дел. Потяните страницу вниз, чтобы повторить.');
        this.loading.set(false);
        this.loaded.emit(null);
      }
    });
  }

  setFilter(key: BankAttentionGroupKey): void {
    this.filter.set(key);
    this.expanded.set(false);
  }

  toggle(): void {
    this.expanded.update(value => !value);
  }

  toggleAuto(): void {
    this.autoOpen.update(value => !value);
  }

  actionsFor(item: BankAttentionItem): BankAttentionAction[] {
    if (this.guards) return bankAttentionActions(item, this.guards);
    return item.orderId ? [{ key: 'journal', label: 'В журнале', tone: 'plain' }] : [];
  }

  act(item: BankAttentionItem, key: BankAttentionActionKey): void {
    if (this.busy) return;
    this.action.emit({ item, key });
  }

  headline(item: BankAttentionItem): string {
    return bankAttentionHeadline(item);
  }

  route(item: BankAttentionItem): string {
    return bankAttentionRoute(item);
  }

  /** What is known about the receipt of the payment the matter is about. */
  receipt(item: BankAttentionItem): PaymentReceiptLine | null {
    return paymentReceiptLine(item.link?.receipt);
  }

  waiting(item: BankAttentionItem): string {
    return bankAttentionWaiting(item.since, this.now());
  }

  overdue(item: BankAttentionItem): boolean {
    return bankAttentionOverdue(item.since, this.now());
  }

  autoWhen(item: BankAttentionItem): string {
    return bankAutoConfirmWhen(item.deadlineAt, this.now());
  }

  formatDate(value: string | null | undefined): string {
    return formatBankMoment(value);
  }

  trackItem(item: BankAttentionItem): string {
    return `${item.kind}:${item.approvalId ?? item.reviewId ?? item.paymentLinkId ?? item.orderId}`;
  }
}
