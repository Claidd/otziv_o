import {
  bankMonthLabel,
  bankNowStats,
  bankRecipientPeriod,
  bankRecipientRole,
  bankTotalsScope
} from './bank-totals';

describe('«Итоги» of the bank page', () => {
  it('shows five figures of the journal, each with the filter of «Платежи» it opens', () => {
    const stats = bankNowStats({
      paid: 12, active: 7, manualPending: 3, rejected: 1, refunded: 2, confirmed: 10, notificationsSent: 9,
      notificationErrors: 1
    });

    expect(stats.map(stat => [stat.label, stat.value, stat.filter])).toEqual([
      ['Оплачено', '12', 'paid'],
      ['Ждут оплаты', '7', 'active'],
      ['Ошибки', '1', 'failed'],
      ['Возвраты и отмены', '2', 'refunded'],
      ['Клиенту сообщено об оплате', '9 из 10', 'paid']
    ]);
    expect(stats.map(stat => stat.tone)).toEqual(['good', 'wait', 'bad', 'plain', 'bad']);
    expect(stats[1].note).toBe('переводом на карту: 3');
    expect(stats[4].note).toBe('не дошло: 1');
  });

  it('keeps a quiet tone for zeroes and writes no «из» without confirmed payments', () => {
    const stats = bankNowStats({
      paid: 0, active: 0, manualPending: 0, rejected: 0, refunded: 0, confirmed: 0, notificationsSent: 0,
      notificationErrors: 0
    });

    expect(stats.map(stat => stat.value)).toEqual(['0', '0', '0', '0', '0']);
    expect(stats.every(stat => stat.tone === 'plain')).toBe(true);
    expect(stats.every(stat => stat.note === '')).toBe(true);
  });

  it('shows nothing before the journal has answered and counts a missing figure as zero', () => {
    expect(bankNowStats(null)).toEqual([]);
    expect(bankNowStats(undefined)).toEqual([]);
    expect(bankNowStats({ paid: 4 }).map(stat => stat.value)).toEqual(['4', '0', '0', '0', '0']);
  });

  it('says what the figures are counted over and never names the status filter', () => {
    expect(bankTotalsScope('LIVE', '', '', '')).toBe('Текущие платежи');
    expect(bankTotalsScope('ARCHIVE', null, undefined, null)).toBe('Архив');
    expect(bankTotalsScope('LIVE', ' 26710 ', '', '')).toBe('Текущие платежи · поиск «26710»');
    expect(bankTotalsScope('LIVE', '', '2026-11-01', '2026-11-30'))
      .toBe('Текущие платежи · с 01.11.2026 по 30.11.2026');
    expect(bankTotalsScope('LIVE', '', '2026-11-01', '')).toBe('Текущие платежи · с 01.11.2026');
    expect(bankTotalsScope('ARCHIVE', 'тенты', '', '2026-11-30')).toBe('Архив · поиск «тенты» · по 30.11.2026');
    expect(bankTotalsScope('LIVE', '', 'вчера', '')).toBe('Текущие платежи');
  });

  it('names a month in words', () => {
    expect(bankMonthLabel('2026-11')).toBe('ноябрь 2026');
    expect(bankMonthLabel('2026-01')).toBe('январь 2026');
    expect(bankMonthLabel(' 2026-12 ')).toBe('декабрь 2026');
    expect(bankMonthLabel('2026-13')).toBe('2026-13');
    expect(bankMonthLabel('ноябрь')).toBe('ноябрь');
    expect(bankMonthLabel(null)).toBe('');
  });

  it('says who the recipient is in a word, never by a profile number', () => {
    expect(bankRecipientRole({ accountingDestinationKind: 'OWNER', attributionKnown: true })).toBe('владелец');
    expect(bankRecipientRole({ accountingDestinationKind: 'CONTRACTOR_PROFILE', accountingRecipientType: 'SPECIALIST' }))
      .toBe('специалист');
    expect(bankRecipientRole({ accountingDestinationKind: 'CONTRACTOR_PROFILE', accountingRecipientType: 'MANAGER' }))
      .toBe('менеджер');
    expect(bankRecipientRole({ accountingDestinationKind: 'MANUAL_PAYMENT_TASK', manualPaymentTaskTargetKind: 'EXTERNAL_TASK' }))
      .toBe('внешний получатель');
    expect(bankRecipientRole({ accountingDestinationKind: 'MANUAL_PAYMENT_TASK', manualPaymentTaskTargetKind: 'OWNER' }))
      .toBe('платёжное задание');
    expect(bankRecipientRole({ attributionKnown: false, accountingDestinationKind: 'OWNER' })).toBe('получатель не записан');
    expect(bankRecipientRole({})).toBe('получатель');
  });

  it('prints the days of the first and the last transfer as a short period', () => {
    expect(bankRecipientPeriod('2026-11-03T10:00:00', '2026-11-28T18:30:00')).toBe('с 03.11 по 28.11');
    expect(bankRecipientPeriod('2026-11-03T10:00:00', '2026-11-03T18:30:00')).toBe('03.11');
    expect(bankRecipientPeriod('2026-11-03T10:00:00', null)).toBe('03.11');
    expect(bankRecipientPeriod(null, '2026-11-28T18:30:00')).toBe('28.11');
    expect(bankRecipientPeriod(null, undefined)).toBe('');
    expect(bankRecipientPeriod('нет даты', 'тоже нет')).toBe('');
  });
});
