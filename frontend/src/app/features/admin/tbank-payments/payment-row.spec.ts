import type { AdminPaymentLinkResponse } from '../../../core/payments.api';
import {
  paymentRowAmount,
  paymentRowFacts,
  paymentRowLabel,
  paymentRowRoute,
  paymentRowStatus,
  paymentRowTone,
  paymentRowWhen
} from './payment-row';

const link = (patch: Partial<AdminPaymentLinkResponse> = {}): AdminPaymentLinkResponse => ({
  id: 9386, orderId: 21129, companyTitle: 'Мир тентов', amount: 2000, amountKopecks: 200_000, status: 'CONFIRMED',
  paymentMethod: 'MANUAL_MOBILE_BANK', manualRecipientName: 'Вика Ц.', createdAt: '2026-11-27T10:15:00',
  paidAt: '2026-11-28T12:40:00', archived: false, ...patch
} as AdminPaymentLinkResponse);

describe('short journal row of a payment', () => {
  it('names every status in plain words and falls back to the raw value of an unknown one', () => {
    expect(paymentRowStatus(link({ status: 'CONFIRMED' }))).toBe('Оплачен');
    expect(paymentRowStatus(link({ status: 'WAITING_MANUAL_PAYMENT' }))).toBe('Ждёт перевод');
    expect(paymentRowStatus(link({ status: 'MANUAL_REPORTED' }))).toBe('Клиент сообщил об оплате');
    expect(paymentRowStatus(link({ status: 'NEEDS_RECONCILIATION' }))).toBe('Нужна сверка с банком');
    expect(paymentRowStatus(link({ status: 'AMOUNT_MISMATCH' }))).toBe('Пришла другая сумма');
    expect(paymentRowStatus(link({ status: 'EXPIRED' }))).toBe('Истёк срок');
    expect(paymentRowStatus(link({ status: 'SOMETHING_NEW' }))).toBe('SOMETHING_NEW');
  });

  it('reads a payment under an open check by the state of the check, not by the row status', () => {
    for (const running of ['PENDING_DELIVERY', 'WAITING', 'SETTLING', 'ADMIN_SETTLING']) {
      expect(paymentRowStatus(link({ status: 'CONFIRMED' }), running)).toBe('Идёт проверка 24 часа');
      expect(paymentRowTone(link({ status: 'CONFIRMED' }), running)).toBe('wait');
    }
    expect(paymentRowStatus(link({ status: 'CONFIRMED' }), 'DISPUTED')).toBe('Получатель оспорил оплату');
    expect(paymentRowTone(link({ status: 'CONFIRMED' }), 'DISPUTED')).toBe('problem');
    expect(paymentRowStatus(link({ status: 'CONFIRMED' }), 'NEEDS_ATTENTION')).toBe('Проверка остановлена');
    expect(paymentRowTone(link({ status: 'CONFIRMED' }), 'NEEDS_ATTENTION')).toBe('problem');
    // No open check: the row speaks for itself.
    expect(paymentRowStatus(link({ status: 'CONFIRMED' }), null)).toBe('Оплачен');
    expect(paymentRowStatus(link({ status: 'CONFIRMED' }), '')).toBe('Оплачен');
    expect(paymentRowLabel(link(), 'Мир тентов', 'DISPUTED')).toContain('Получатель оспорил оплату');
  });

  it('colours a row by what it means: paid, awaited, returned, a problem, or nothing to do', () => {
    expect(paymentRowTone(link({ status: 'CONFIRMED' }))).toBe('paid');
    expect(paymentRowTone(link({ status: 'TEST_CONFIRMED' }))).toBe('paid');
    expect(paymentRowTone(link({ status: 'WAITING_MANUAL_PAYMENT' }))).toBe('wait');
    expect(paymentRowTone(link({ status: 'CREATED' }))).toBe('wait');
    expect(paymentRowTone(link({ status: 'REFUNDED' }))).toBe('returned');
    expect(paymentRowTone(link({ status: 'CANCELED' }))).toBe('returned');
    expect(paymentRowTone(link({ status: 'FAILED' }))).toBe('problem');
    expect(paymentRowTone(link({ status: 'NEEDS_RECONCILIATION' }))).toBe('problem');
    expect(paymentRowTone(link({ status: 'AMOUNT_MISMATCH' }))).toBe('problem');
    // Nobody paid an expired link and nothing has to be fixed: it is not an error.
    expect(paymentRowTone(link({ status: 'EXPIRED' }))).toBe('quiet');
    expect(paymentRowTone(link({ status: 'CREATED', archived: true }))).toBe('quiet');
    expect(paymentRowTone(link({ status: 'SOMETHING_NEW' }))).toBe('quiet');
  });

  it('says how the client pays and to whom, by name and never by a number', () => {
    expect(paymentRowRoute(link())).toBe('Перевод на карту → Вика Ц.');
    expect(paymentRowRoute(link({ manualRecipientName: ' ', specialistName: 'Анжелика Б.' }))).toBe('Перевод на карту → Анжелика Б.');
    expect(paymentRowRoute(link({ manualRecipientName: null, specialistName: null }))).toBe('Перевод на карту');
    expect(paymentRowRoute(link({ paymentMethod: 'MANUAL_EXTERNAL_LINK' }))).toBe('Перевод по ссылке → Вика Ц.');
    expect(paymentRowRoute(link({ manualPaymentType: 'EXTERNAL_LINK' }))).toBe('Перевод по ссылке → Вика Ц.');
    expect(paymentRowRoute(link({ paymentMethod: 'SBP_QR' }))).toBe('СБП');
    expect(paymentRowRoute(link({ paymentMethod: 'BANK_FORM' }))).toBe('Карта через банк');
    expect(paymentRowRoute(link({ paymentMethod: 'OWNER_PAPER_INVOICE' }))).toBe('Счёт и акт');
    expect(paymentRowRoute(link({ paymentMethod: undefined }))).toBe('Карта через банк');
  });

  it('dates the row by the payment, otherwise by the issue', () => {
    expect(paymentRowWhen(link())).toBe('оплачен 28.11 12:40');
    expect(paymentRowWhen(link({ paidAt: null }))).toBe('выставлен 27.11 10:15');
    expect(paymentRowWhen(link({ paidAt: 'нет даты' }))).toBe('выставлен 27.11 10:15');
    expect(paymentRowWhen(link({ paidAt: null, createdAt: '' }))).toBe('');
  });

  it('prints the amount in roubles without needless kopecks', () => {
    expect(paymentRowAmount(link())).toBe('2 000 ₽');
    expect(paymentRowAmount(link({ amountKopecks: 125_050 }))).toBe('1 250,50 ₽');
  });

  it('joins order, way and moment into one line and skips what is absent', () => {
    expect(paymentRowFacts(link())).toBe('заказ №21129 · Перевод на карту → Вика Ц. · оплачен 28.11 12:40');
    expect(paymentRowFacts(link({ orderId: null, paidAt: null, createdAt: '' }))).toBe('Перевод на карту → Вика Ц.');
  });

  it('gives the whole row one spoken label that ends with what a press does', () => {
    expect(paymentRowLabel(link(), 'Мир тентов')).toBe(
      'Мир тентов, 2 000 ₽, Оплачен, заказ №21129 · Перевод на карту → Вика Ц. · оплачен 28.11 12:40. Открыть карточку платежа');
  });
});
