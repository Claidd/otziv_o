import type { AdminPaymentLinkResponse } from '../../../core/payments.api';
import { formatBankMoment, formatBankMoney } from './bank-attention-actions';

/**
 * One payment as a short line of the journal: whose money, how much, in what state, by what way and when. All the
 * rest (requisites, identifiers, every date, the actions) is in the payment card that opens on the line.
 */
export type PaymentRowTone = 'paid' | 'wait' | 'returned' | 'problem' | 'quiet';

const STATUS_LABELS: Record<string, string> = {
  CREATED: 'Создан',
  INITIATED: 'Открыта форма банка',
  AUTHORIZED: 'Авторизован',
  WAITING_MANUAL_PAYMENT: 'Ждёт перевод',
  MANUAL_REPORTED: 'Клиент сообщил об оплате',
  TEST_CONFIRMED: 'Тест оплачен',
  CONFIRMED: 'Оплачен',
  AMOUNT_MISMATCH: 'Пришла другая сумма',
  REJECTED: 'Отклонён банком',
  CANCELED: 'Отменён',
  REVERSED: 'Отменён полностью',
  PARTIAL_REVERSED: 'Отменён частично',
  REFUNDED: 'Возвращён',
  PARTIAL_REFUNDED: 'Возвращён частично',
  EXPIRED: 'Истёк срок',
  FAILED: 'Ошибка',
  NEEDS_RECONCILIATION: 'Нужна сверка с банком'
};

const PAID = new Set(['CONFIRMED', 'TEST_CONFIRMED', 'AUTHORIZED']);
const WAITING = new Set(['WAITING_MANUAL_PAYMENT', 'MANUAL_REPORTED', 'CREATED', 'INITIATED']);
const RETURNED = new Set(['REFUNDED', 'PARTIAL_REFUNDED', 'REVERSED', 'PARTIAL_REVERSED', 'CANCELED']);
const PROBLEM = new Set(['REJECTED', 'FAILED', 'NEEDS_RECONCILIATION', 'AMOUNT_MISMATCH']);

const REVIEW_STOPPED: Record<string, string> = {
  DISPUTED: 'Получатель оспорил оплату',
  NEEDS_ATTENTION: 'Проверка остановлена'
};

/**
 * A payment marked by a manager reads by the state of its open check, whatever the row status is: the check
 * runs its 24 hours, or the recipient objected, or it stopped and waits for a person.
 */
export function paymentRowStatus(
  link: Pick<AdminPaymentLinkResponse, 'status'>, reviewStatus: string | null | undefined = null
): string {
  if (reviewStatus) return REVIEW_STOPPED[reviewStatus] ?? 'Идёт проверка 24 часа';
  return STATUS_LABELS[link.status] ?? link.status;
}

/** An expired link is not a problem: nobody paid, nothing has to be fixed. */
export function paymentRowTone(
  link: Pick<AdminPaymentLinkResponse, 'status' | 'archived'>, reviewStatus: string | null | undefined = null
): PaymentRowTone {
  if (reviewStatus) return REVIEW_STOPPED[reviewStatus] ? 'problem' : 'wait';
  if (PAID.has(link.status)) return 'paid';
  if (PROBLEM.has(link.status)) return 'problem';
  if (RETURNED.has(link.status)) return 'returned';
  if (WAITING.has(link.status)) return link.archived ? 'quiet' : 'wait';
  return 'quiet';
}

/** «Перевод на карту → Вика Ц.», «СБП», «Карта через банк», «Счёт и акт». */
export function paymentRowRoute(link: Pick<AdminPaymentLinkResponse,
  'paymentMethod' | 'manualPaymentType' | 'manualRecipientName' | 'specialistName'>): string {
  const method = link.paymentMethod ?? '';
  if (method === 'OWNER_PAPER_INVOICE') return 'Счёт и акт';
  if (method === 'SBP_QR') return 'СБП';
  if (method !== 'MANUAL_MOBILE_BANK' && method !== 'MANUAL_EXTERNAL_LINK') return 'Карта через банк';
  const external = method === 'MANUAL_EXTERNAL_LINK' || link.manualPaymentType === 'EXTERNAL_LINK';
  const way = external ? 'Перевод по ссылке' : 'Перевод на карту';
  const recipient = (link.manualRecipientName ?? '').trim() || (link.specialistName ?? '').trim();
  return recipient ? `${way} → ${recipient}` : way;
}

/** The moment that matters for the row: when it was paid, otherwise when it was issued. */
export function paymentRowWhen(link: Pick<AdminPaymentLinkResponse, 'paidAt' | 'createdAt'>): string {
  const paid = link.paidAt ? formatBankMoment(link.paidAt) : '';
  if (paid && paid !== '—') return `оплачен ${paid}`;
  const created = formatBankMoment(link.createdAt);
  return created === '—' ? '' : `выставлен ${created}`;
}

export function paymentRowAmount(link: Pick<AdminPaymentLinkResponse, 'amountKopecks'>): string {
  return formatBankMoney(link.amountKopecks);
}

/** Second line of the row: order, way and moment, without empty parts. */
export function paymentRowFacts(link: AdminPaymentLinkResponse): string {
  return [
    link.orderId ? `заказ №${link.orderId}` : '',
    paymentRowRoute(link),
    paymentRowWhen(link)
  ].filter(Boolean).join(' · ');
}

/** What a screen reader hears for the whole row. */
export function paymentRowLabel(
  link: AdminPaymentLinkResponse, title: string, reviewStatus: string | null | undefined = null
): string {
  return [title, paymentRowAmount(link), paymentRowStatus(link, reviewStatus), paymentRowFacts(link)]
    .filter(Boolean).join(', ') + '. Открыть карточку платежа';
}
