import type {
  AdminPaymentLinkResponse,
  BankAttentionItem,
  SpecialistPaymentReview,
  SpecialistPaymentReviewStatus
} from '../../../core/payments.api';
import {
  bankAttentionActions,
  bankAttentionGroupOf,
  bankAttentionGroups,
  bankAttentionHeadline,
  bankAttentionOverdue,
  bankAttentionRoute,
  bankAttentionWaiting,
  bankAutoConfirmWhen,
  formatBankMoney,
  pluralPayments,
  reviewCanMarkAbsent,
  reviewCanReconcile,
  reviewCanVerify,
  type BankAttentionGuards
} from './bank-attention-actions';

const link = (patch: Partial<AdminPaymentLinkResponse> = {}): AdminPaymentLinkResponse => ({
  id: 9386, orderId: 21129, companyTitle: 'Мир тентов', paymentMethod: 'MANUAL_MOBILE_BANK',
  manualRecipientName: 'Вика Ц.', status: 'MANUAL_REPORTED', ...patch
} as AdminPaymentLinkResponse);

const item = (patch: Partial<BankAttentionItem> = {}): BankAttentionItem => ({
  kind: 'CLIENT_REPORTED', title: 'Клиент сообщил об оплате', detail: 'Сверьте поступление.',
  orderId: 21129, companyTitle: 'Мир тентов', orderStatus: 'Выставлен счёт', paymentLinkId: 9386,
  approvalId: null, reviewId: null, amountKopecks: 200_000, since: '2026-11-28T10:00:00', link: link(), ...patch
});

const review = (status: SpecialistPaymentReviewStatus, patch: Partial<SpecialistPaymentReview> = {}): SpecialistPaymentReview => ({
  id: 300, orderId: 21129, paymentLinkId: 9386, amountKopecks: 200_000, recipientUserId: 22, status,
  requestedAt: '2026-11-29T18:02:00', notifiedAt: null, deadlineAt: '2026-11-30T18:02:00', lastError: null,
  retryNotificationAllowed: false, ...patch
});

const guards = (allowed: Partial<Record<keyof Omit<BankAttentionGuards, 'review'>, boolean>> = {},
                reviews: SpecialistPaymentReview[] = []): BankAttentionGuards => ({
  canInspectOwnerApproval: () => allowed.canInspectOwnerApproval === true,
  canConfirmContractorSource: () => allowed.canConfirmContractorSource === true,
  canConfirmManual: () => allowed.canConfirmManual === true,
  canCloseManualAsUnpaid: () => allowed.canCloseManualAsUnpaid === true,
  review: id => reviews.find(candidate => candidate.id === id)
});

const keys = (target: BankAttentionItem, source: BankAttentionGuards) =>
  bankAttentionActions(target, source).map(action => action.key);

describe('buttons of a «Решить» card', () => {
  it('offers exactly what the journal guards allow for a payment row, the confirming action first', () => {
    expect(keys(item(), guards({ canConfirmManual: true, canCloseManualAsUnpaid: true })))
      .toEqual(['confirmManual', 'closeUnpaid', 'journal']);
    expect(keys(item(), guards({ canConfirmContractorSource: true, canCloseManualAsUnpaid: true })))
      .toEqual(['contractorAudit', 'closeUnpaid', 'journal']);
  });

  it('leaves only the way to the journal when no guard allows an action', () => {
    expect(keys(item(), guards())).toEqual(['journal']);
  });

  it('never offers a payment action without the live payment row', () => {
    const everything = guards({
      canInspectOwnerApproval: true, canConfirmContractorSource: true, canConfirmManual: true, canCloseManualAsUnpaid: true
    });
    expect(keys(item({ link: null }), everything)).toEqual(['journal']);
    expect(keys(item({ kind: 'OWNER_APPROVAL', link: null, approvalId: 45 }), everything)).toEqual(['journal']);
    expect(keys(item({ link: undefined, orderId: null }), everything)).toEqual([]);
  });

  it('opens the owner request only through its own guard and never mixes in transfer actions', () => {
    const owner = item({ kind: 'OWNER_APPROVAL', approvalId: 45, link: link({ paymentMethod: 'TBANK_CARD', status: 'CREATED' }) });
    expect(keys(owner, guards({ canInspectOwnerApproval: true, canConfirmManual: true, canCloseManualAsUnpaid: true })))
      .toEqual(['ownerApproval', 'journal']);
    expect(keys(owner, guards({ canConfirmManual: true, canCloseManualAsUnpaid: true }))).toEqual(['journal']);
  });

  it('offers the check actions of a disputed payment and ignores the journal guards for it', () => {
    const disputed = item({ kind: 'SPECIALIST_REVIEW', reviewId: 300 });
    const everything = { canConfirmManual: true, canCloseManualAsUnpaid: true, canConfirmContractorSource: true };
    expect(keys(disputed, guards(everything, [review('DISPUTED')])))
      .toEqual(['reviewReceived', 'reviewAbsent', 'journal']);
    expect(keys(disputed, guards(everything, [review('NEEDS_ATTENTION')])))
      .toEqual(['reviewReceived', 'reviewAbsent', 'reviewReconcile', 'journal']);
  });

  it('offers nothing but the journal for a check that is not in the open list', () => {
    const disputed = item({ kind: 'SPECIALIST_REVIEW', reviewId: 300 });
    expect(keys(disputed, guards({ canConfirmManual: true }, []))).toEqual(['journal']);
    expect(keys(disputed, guards({}, [review('CONFIRMED')]))).toEqual(['journal']);
    expect(keys(disputed, guards({}, [review('SUPERSEDED')]))).toEqual(['journal']);
  });

  it('follows the state of a self-confirming payment', () => {
    const waiting = item({ kind: 'AUTO_CONFIRMING', reviewId: 300 });
    expect(keys(waiting, guards({}, [review('WAITING')]))).toEqual(['reviewReceived', 'reviewAbsent', 'journal']);
    expect(keys(waiting, guards({}, [review('PENDING_DELIVERY', { retryNotificationAllowed: true })])))
      .toEqual(['reviewAbsent', 'reviewRetry', 'journal']);
    expect(keys(waiting, guards({}, [review('SETTLING')]))).toEqual(['reviewReconcile', 'journal']);
    expect(keys(waiting, guards({}, [review('ADMIN_SETTLING')]))).toEqual(['reviewReconcile', 'journal']);
  });

  it('gives every open status of a check at least one action and closed statuses none', () => {
    const open: SpecialistPaymentReviewStatus[] = ['PENDING_DELIVERY', 'WAITING', 'SETTLING', 'ADMIN_SETTLING', 'DISPUTED', 'NEEDS_ATTENTION'];
    const closed: SpecialistPaymentReviewStatus[] = ['CONFIRMED', 'SUPERSEDED'];
    for (const status of open) {
      const candidate = review(status);
      expect(reviewCanVerify(candidate) || reviewCanMarkAbsent(candidate) || reviewCanReconcile(candidate), status).toBe(true);
    }
    for (const status of closed) {
      const candidate = review(status);
      expect(reviewCanVerify(candidate) || reviewCanMarkAbsent(candidate) || reviewCanReconcile(candidate), status).toBe(false);
    }
  });
});

describe('what a «Решить» card says', () => {
  it('names the company and the amount first, without kopecks for whole roubles', () => {
    expect(bankAttentionHeadline(item())).toBe('Мир тентов · 2 000 ₽');
    expect(bankAttentionHeadline(item({ amountKopecks: 120_050 }))).toBe('Мир тентов · 1 200,50 ₽');
    expect(bankAttentionHeadline(item({ companyTitle: null, link: null }))).toBe('Заказ №21129 · 2 000 ₽');
    expect(bankAttentionHeadline(item({ companyTitle: ' ', link: link({ companyTitle: 'Из журнала' }) })))
      .toBe('Из журнала · 2 000 ₽');
    expect(formatBankMoney(null)).toBe('—');
  });

  it('says where the money went with the recipient name, never an internal number', () => {
    expect(bankAttentionRoute(item())).toBe('Перевод по телефону → Вика Ц.');
    expect(bankAttentionRoute(item({ link: link({ manualPaymentType: 'EXTERNAL_LINK', manualRecipientName: ' ' }) })))
      .toBe('Перевод по ссылке');
    expect(bankAttentionRoute(item({ link: link({ paymentMethod: 'SBP_QR' }) }))).toBe('Оплата по СБП');
    expect(bankAttentionRoute(item({ link: link({ paymentMethod: 'TBANK_CARD' }) }))).toBe('Оплата по ссылке банка');
    expect(bankAttentionRoute(item({ kind: 'OWNER_APPROVAL', link: null }))).toBe('Перевод владельцу');
    expect(bankAttentionRoute(item({ link: null }))).toBe('');
  });

  it('counts the wait in hours within a day and in days afterwards', () => {
    const now = new Date('2026-11-30T12:00:00').getTime();
    expect(bankAttentionWaiting('2026-11-30T11:30:00', now)).toBe('меньше часа');
    expect(bankAttentionWaiting('2026-11-30T09:00:00', now)).toBe('ждёт 3 ч');
    expect(bankAttentionWaiting('2026-11-29T12:00:00', now)).toBe('ждёт 1 дн.');
    expect(bankAttentionWaiting('2026-11-16T12:00:00', now)).toBe('ждёт 14 дн.');
    expect(bankAttentionWaiting(null, now)).toBe('срок неизвестен');
    expect(bankAttentionWaiting('not a date', now)).toBe('срок неизвестен');
    expect(bankAttentionOverdue('2026-11-27T12:00:00', now)).toBe(true);
    expect(bankAttentionOverdue('2026-11-27T12:00:01', now)).toBe(false);
    expect(bankAttentionOverdue(null, now)).toBe(false);
  });

  it('tells when a marked payment confirms itself', () => {
    const now = new Date('2026-11-30T12:00:00').getTime();
    expect(bankAutoConfirmWhen('2026-11-30T15:10:00', now)).toBe('через 3 ч');
    expect(bankAutoConfirmWhen('2026-11-30T12:20:00', now)).toBe('меньше чем через час');
    expect(bankAutoConfirmWhen('2026-11-30T11:59:00', now)).toBe('срок вышел, подтверждается');
    expect(bankAutoConfirmWhen('2026-12-02T18:02:00', now)).toBe('02.12 18:02');
    expect(bankAutoConfirmWhen(null, now)).toBe('срок уточняется');
  });

  it('declines the count of payments', () => {
    expect([1, 2, 4, 5, 11, 12, 21, 22, 25, 101, 111].map(pluralPayments)).toEqual([
      '1 оплата', '2 оплаты', '4 оплаты', '5 оплат', '11 оплат', '12 оплат', '21 оплата', '22 оплаты', '25 оплат',
      '101 оплата', '111 оплат'
    ]);
  });
});

describe('kinds of matters in «Решить»', () => {
  it('puts every kind into one group and shows only the groups that have entries', () => {
    expect(bankAttentionGroupOf(item({ kind: 'OWNER_APPROVAL' }))).toBe('owner');
    expect(bankAttentionGroupOf(item({ kind: 'SPECIALIST_REVIEW' }))).toBe('dispute');
    expect(bankAttentionGroupOf(item({ kind: 'CLIENT_REPORTED' }))).toBe('reconcile');
    expect(bankAttentionGroupOf(item({ kind: 'LINK_RECONCILIATION' }))).toBe('reconcile');
    const groups = bankAttentionGroups([
      item({ kind: 'OWNER_APPROVAL' }), item({ kind: 'CLIENT_REPORTED' }), item({ kind: 'LINK_RECONCILIATION' })
    ]);
    expect(groups).toEqual([
      { key: 'all', label: 'Все', count: 3 },
      { key: 'reconcile', label: 'Сверить', count: 2 },
      { key: 'owner', label: 'Владельцу', count: 1 }
    ]);
    expect(bankAttentionGroups([])).toEqual([{ key: 'all', label: 'Все', count: 0 }]);
  });
});
