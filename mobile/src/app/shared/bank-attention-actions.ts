import type { AdminPaymentLinkResponse } from '../core/api.service';
import type { BankAttentionItem, SpecialistPaymentReview } from '../core/payment-administration.api';

/**
 * «Банк → Решить»: what a card shows and which buttons it offers. Pure functions, so the rules are tested
 * without a browser. The buttons only open the windows the journal already has; whether an action is allowed
 * is decided by the same guards as in the journal, and the server checks it again.
 */
export type BankAttentionActionKey =
  | 'ownerApproval'
  | 'contractorAudit'
  | 'confirmManual'
  | 'closeUnpaid'
  | 'reviewReceived'
  | 'reviewAbsent'
  | 'reviewReconcile'
  | 'reviewRetry'
  | 'journal';

export interface BankAttentionAction {
  key: BankAttentionActionKey;
  label: string;
  tone: 'primary' | 'danger' | 'plain';
}

/** The journal's own guards for a payment row, and the open manual payment check by its number. */
export interface BankAttentionGuards {
  canInspectOwnerApproval(link: AdminPaymentLinkResponse): boolean;
  canConfirmContractorSource(link: AdminPaymentLinkResponse): boolean;
  canConfirmManual(link: AdminPaymentLinkResponse): boolean;
  canCloseManualAsUnpaid(link: AdminPaymentLinkResponse): boolean;
  review(reviewId: number): SpecialistPaymentReview | undefined;
}

export type BankAttentionGroupKey = 'all' | 'reconcile' | 'dispute' | 'owner';

export interface BankAttentionGroup {
  key: BankAttentionGroupKey;
  label: string;
  count: number;
}

const GROUP_LABELS: Record<Exclude<BankAttentionGroupKey, 'all'>, string> = {
  reconcile: 'Сверить',
  dispute: 'Споры',
  owner: 'Владельцу'
};

export function reviewCanVerify(review: SpecialistPaymentReview): boolean {
  return ['WAITING', 'DISPUTED', 'NEEDS_ATTENTION'].includes(review.status);
}

export function reviewCanMarkAbsent(review: SpecialistPaymentReview): boolean {
  return ['PENDING_DELIVERY', 'WAITING', 'DISPUTED', 'NEEDS_ATTENTION'].includes(review.status);
}

export function reviewCanReconcile(review: SpecialistPaymentReview): boolean {
  return ['SETTLING', 'ADMIN_SETTLING', 'NEEDS_ATTENTION'].includes(review.status);
}

export function reviewCanRetry(review: SpecialistPaymentReview): boolean {
  return review.retryNotificationAllowed === true;
}

/**
 * Buttons of one card, the main one first. A card whose payment row or check is not known offers only the
 * way to the journal: a button that cannot act is never shown.
 */
export function bankAttentionActions(item: BankAttentionItem, guards: BankAttentionGuards): BankAttentionAction[] {
  const actions: BankAttentionAction[] = [];
  const link = item.link ?? null;
  if (item.reviewId != null) {
    const review = guards.review(item.reviewId);
    if (review) {
      if (reviewCanVerify(review)) actions.push({ key: 'reviewReceived', label: 'Деньги поступили', tone: 'primary' });
      if (reviewCanMarkAbsent(review)) actions.push({ key: 'reviewAbsent', label: 'Платежа нет', tone: 'danger' });
      if (reviewCanReconcile(review)) actions.push({ key: 'reviewReconcile', label: 'Сверить состояние', tone: 'plain' });
      if (reviewCanRetry(review)) actions.push({ key: 'reviewRetry', label: 'Повторить уведомление', tone: 'plain' });
    }
  } else if (link && item.kind === 'OWNER_APPROVAL') {
    if (guards.canInspectOwnerApproval(link)) {
      actions.push({ key: 'ownerApproval', label: 'Открыть запрос', tone: 'primary' });
    }
  } else if (link) {
    if (guards.canConfirmContractorSource(link)) {
      actions.push({ key: 'contractorAudit', label: 'Сверить поступление', tone: 'primary' });
    }
    if (guards.canConfirmManual(link)) {
      actions.push({ key: 'confirmManual', label: 'Подтвердить оплату', tone: 'primary' });
    }
    if (guards.canCloseManualAsUnpaid(link)) {
      actions.push({ key: 'closeUnpaid', label: 'Платежа нет', tone: 'danger' });
    }
  }
  if (item.orderId) actions.push({ key: 'journal', label: 'В журнале', tone: 'plain' });
  return actions;
}

export function bankAttentionGroupOf(item: BankAttentionItem): Exclude<BankAttentionGroupKey, 'all'> {
  if (item.kind === 'OWNER_APPROVAL') return 'owner';
  if (item.kind === 'SPECIALIST_REVIEW') return 'dispute';
  return 'reconcile';
}

/** «Все» and every kind that has entries; a kind without entries gets no chip. */
export function bankAttentionGroups(items: readonly BankAttentionItem[]): BankAttentionGroup[] {
  const counts: Record<Exclude<BankAttentionGroupKey, 'all'>, number> = { reconcile: 0, dispute: 0, owner: 0 };
  for (const item of items) counts[bankAttentionGroupOf(item)] += 1;
  const groups: BankAttentionGroup[] = [{ key: 'all', label: 'Все', count: items.length }];
  for (const key of ['reconcile', 'dispute', 'owner'] as const) {
    if (counts[key] > 0) groups.push({ key, label: GROUP_LABELS[key], count: counts[key] });
  }
  return groups;
}

/** «Золотые квадраты · 1 800 ₽»: whose money and how much, before anything else. */
export function bankAttentionHeadline(item: BankAttentionItem): string {
  const company = item.companyTitle?.trim() || item.link?.companyTitle?.trim()
    || (item.orderId ? `Заказ №${item.orderId}` : 'Платёж без заказа');
  return `${company} · ${formatBankMoney(item.amountKopecks)}`;
}

/** Where the money went, in words: the way of payment and the recipient's name instead of internal numbers. */
export function bankAttentionRoute(item: BankAttentionItem): string {
  if (item.kind === 'OWNER_APPROVAL') return 'Перевод владельцу';
  const link = item.link;
  if (!link) return '';
  const manual = link.paymentMethod === 'MANUAL_MOBILE_BANK' || link.paymentMethod === 'MANUAL_EXTERNAL_LINK';
  if (!manual) return link.paymentMethod === 'SBP_QR' ? 'Оплата по СБП' : 'Оплата по ссылке банка';
  const external = link.manualPaymentType === 'EXTERNAL_LINK' || link.paymentMethod === 'MANUAL_EXTERNAL_LINK';
  const way = external ? 'Перевод по ссылке' : 'Перевод по телефону';
  const recipient = link.manualRecipientName?.trim();
  return recipient ? `${way} → ${recipient}` : way;
}

export function formatBankMoney(kopecks: number | null | undefined): string {
  if (kopecks == null || !Number.isFinite(kopecks)) return '—';
  const whole = kopecks % 100 === 0;
  return `${new Intl.NumberFormat('ru-RU', {
    minimumFractionDigits: whole ? 0 : 2, maximumFractionDigits: 2
  }).format(kopecks / 100)} ₽`;
}

/** «29.11 18:02» in the viewer's own time, as everywhere else on the page. */
export function formatBankMoment(value: string | null | undefined): string {
  const time = parseMoment(value);
  if (time == null) return '—';
  return new Intl.DateTimeFormat('ru-RU', {
    day: '2-digit', month: '2-digit', hour: '2-digit', minute: '2-digit'
  }).format(new Date(time)).replace(',', '');
}

/** How long the matter has waited: hours within the first day, days afterwards. */
export function bankAttentionWaiting(since: string | null | undefined, now: number): string {
  const started = parseMoment(since);
  if (started == null) return 'срок неизвестен';
  const minutes = Math.floor((now - started) / 60_000);
  if (minutes < 60) return 'меньше часа';
  const hours = Math.floor(minutes / 60);
  if (hours < 24) return `ждёт ${hours} ч`;
  return `ждёт ${Math.floor(hours / 24)} дн.`;
}

/** Three days without a decision is marked as overdue. */
export function bankAttentionOverdue(since: string | null | undefined, now: number): boolean {
  const started = parseMoment(since);
  return started != null && now - started >= 3 * 86_400_000;
}

/** When a marked payment confirms itself: «через 3 ч» while it is near, the moment itself otherwise. */
export function bankAutoConfirmWhen(deadlineAt: string | null | undefined, now: number): string {
  const deadline = parseMoment(deadlineAt);
  if (deadline == null) return 'срок уточняется';
  const minutes = Math.ceil((deadline - now) / 60_000);
  if (minutes <= 0) return 'срок вышел, подтверждается';
  if (minutes < 60) return 'меньше чем через час';
  const hours = Math.floor(minutes / 60);
  if (hours < 24) return `через ${hours} ч`;
  return formatBankMoment(deadlineAt);
}

/** «6 оплат», «1 оплата», «3 оплаты». */
export function pluralPayments(count: number): string {
  const tens = count % 100;
  const ones = count % 10;
  if (tens >= 11 && tens <= 14) return `${count} оплат`;
  if (ones === 1) return `${count} оплата`;
  if (ones >= 2 && ones <= 4) return `${count} оплаты`;
  return `${count} оплат`;
}

function parseMoment(value: string | null | undefined): number | null {
  if (!value) return null;
  const time = new Date(value).getTime();
  return Number.isFinite(time) ? time : null;
}
