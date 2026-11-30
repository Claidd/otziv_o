import type { AdminPaymentLinkSummaryResponse } from '../../../core/payments.api';

/**
 * «Итоги» of the bank page: a few figures of the journal as it is selected now, each leading to its payments, and
 * the card transfers of a month by recipient. Pure rules; the page only feeds them.
 */
export type BankNowStatFilter = 'paid' | 'active' | 'failed' | 'refunded';

export interface BankNowStat {
  key: string;
  label: string;
  value: string;
  /** Extra words under the figure, when it needs them. */
  note: string;
  tone: 'good' | 'wait' | 'bad' | 'plain';
  /** The status filter of «Платежи» the figure opens. */
  filter: BankNowStatFilter;
}

type SummaryFigures = Pick<AdminPaymentLinkSummaryResponse,
  'paid' | 'active' | 'manualPending' | 'rejected' | 'refunded' | 'confirmed' | 'notificationsSent'
  | 'notificationErrors'>;

/** Nothing is shown before the journal has answered: a row of zeroes would read as «nothing was paid». */
export function bankNowStats(summary: Partial<SummaryFigures> | null | undefined): BankNowStat[] {
  if (!summary) return [];
  const count = (value: number | null | undefined) => Number.isFinite(value) ? Number(value) : 0;
  const paid = count(summary.paid);
  const waiting = count(summary.active);
  const transfers = count(summary.manualPending);
  const failed = count(summary.rejected);
  const refunded = count(summary.refunded);
  const confirmed = count(summary.confirmed);
  const told = count(summary.notificationsSent);
  const untold = count(summary.notificationErrors);
  return [
    { key: 'paid', label: 'Оплачено', value: String(paid), note: '', tone: paid ? 'good' : 'plain', filter: 'paid' },
    {
      key: 'waiting', label: 'Ждут оплаты', value: String(waiting),
      note: transfers ? `переводом на карту: ${transfers}` : '',
      tone: waiting ? 'wait' : 'plain', filter: 'active'
    },
    { key: 'failed', label: 'Ошибки', value: String(failed), note: '', tone: failed ? 'bad' : 'plain', filter: 'failed' },
    {
      key: 'refunded', label: 'Возвраты и отмены', value: String(refunded), note: '',
      tone: 'plain', filter: 'refunded'
    },
    {
      key: 'told', label: 'Клиенту сообщено об оплате', value: confirmed ? `${told} из ${confirmed}` : '0',
      note: untold ? `не дошло: ${untold}` : '', tone: untold ? 'bad' : 'plain', filter: 'paid'
    }
  ];
}

/**
 * What the figures are counted over: the journal source and the search and dates of «Платежи». The status
 * filter is not named: the figures count every status.
 */
export function bankTotalsScope(
  source: string | null | undefined,
  search: string | null | undefined,
  from: string | null | undefined,
  to: string | null | undefined
): string {
  const parts = [source === 'ARCHIVE' ? 'Архив' : 'Текущие платежи'];
  const query = (search ?? '').trim();
  if (query) parts.push(`поиск «${query}»`);
  const day = (value: string | null | undefined) => {
    const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec((value ?? '').trim());
    return match ? `${match[3]}.${match[2]}.${match[1]}` : '';
  };
  const since = day(from);
  const until = day(to);
  if (since && until) parts.push(`с ${since} по ${until}`);
  else if (since) parts.push(`с ${since}`);
  else if (until) parts.push(`по ${until}`);
  return parts.join(' · ');
}

const MONTHS = ['январь', 'февраль', 'март', 'апрель', 'май', 'июнь', 'июль', 'август', 'сентябрь', 'октябрь',
  'ноябрь', 'декабрь'];

/** «2026-11» → «ноябрь 2026»; anything else is returned as it came. */
export function bankMonthLabel(month: string | null | undefined): string {
  const match = /^(\d{4})-(\d{2})$/.exec((month ?? '').trim());
  const index = match ? Number(match[2]) - 1 : -1;
  return match && index >= 0 && index < 12 ? `${MONTHS[index]} ${match[1]}` : (month ?? '').trim();
}

export interface BankRecipientLike {
  accountingDestinationKind?: string | null;
  accountingRecipientType?: string | null;
  manualPaymentTaskTargetKind?: string | null;
  attributionKnown?: boolean;
}

/** Who the recipient is to the company, in one word and without a profile number. */
export function bankRecipientRole(item: BankRecipientLike): string {
  if (item.attributionKnown === false) return 'получатель не записан';
  if (item.accountingDestinationKind === 'OWNER') return 'владелец';
  if (item.accountingDestinationKind === 'MANUAL_PAYMENT_TASK') {
    return item.manualPaymentTaskTargetKind === 'EXTERNAL_TASK' ? 'внешний получатель' : 'платёжное задание';
  }
  if (item.accountingRecipientType === 'SPECIALIST') return 'специалист';
  if (item.accountingRecipientType === 'MANAGER') return 'менеджер';
  if (item.accountingRecipientType === 'OWNER') return 'владелец';
  return 'получатель';
}

/** «с 03.11 по 28.11», «03.11» for one day, nothing when the dates are unknown. */
export function bankRecipientPeriod(first: string | null | undefined, last: string | null | undefined): string {
  const day = (value: string | null | undefined) => {
    const time = value ? new Date(value).getTime() : NaN;
    return Number.isFinite(time)
      ? new Intl.DateTimeFormat('ru-RU', { day: '2-digit', month: '2-digit' }).format(new Date(time))
      : '';
  };
  const from = day(first);
  const to = day(last);
  if (!from && !to) return '';
  if (!to || from === to) return from;
  if (!from) return to;
  return `с ${from} по ${to}`;
}
