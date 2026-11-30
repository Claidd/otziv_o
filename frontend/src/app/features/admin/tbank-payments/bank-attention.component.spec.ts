import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed, type ComponentFixture } from '@angular/core/testing';
import type {
  AdminPaymentLinkResponse,
  BankAttention,
  BankAttentionItem,
  SpecialistPaymentReview
} from '../../../core/payments.api';
import { BankAttentionComponent, type BankAttentionActionEvent } from './bank-attention.component';
import type { BankAttentionGuards } from './bank-attention-actions';

const hoursAgo = (hours: number) => new Date(Date.now() - hours * 3_600_000).toISOString();
const inHours = (hours: number) => new Date(Date.now() + hours * 3_600_000).toISOString();

const link = (patch: Partial<AdminPaymentLinkResponse> = {}): AdminPaymentLinkResponse => ({
  id: 9386, orderId: 21129, companyTitle: 'Мир тентов', paymentMethod: 'MANUAL_MOBILE_BANK',
  manualRecipientName: 'Вика Ц.', status: 'MANUAL_REPORTED', ...patch
} as AdminPaymentLinkResponse);

const item = (patch: Partial<BankAttentionItem> = {}): BankAttentionItem => ({
  kind: 'CLIENT_REPORTED', title: 'Клиент сообщил об оплате', detail: 'Сверьте поступление с выпиской получателя.',
  orderId: 21129, companyTitle: 'Мир тентов', orderStatus: 'Выставлен счёт', paymentLinkId: 9386,
  approvalId: null, reviewId: null, amountKopecks: 200_000, since: hoursAgo(30), link: link(), ...patch
});

const waitingReview: SpecialistPaymentReview = {
  id: 300, orderId: 27987, paymentLinkId: 9381, amountKopecks: 100_000, recipientUserId: 22, status: 'WAITING',
  requestedAt: hoursAgo(2), notifiedAt: hoursAgo(2), deadlineAt: inHours(22), lastError: null, retryNotificationAllowed: false
};

const guards: BankAttentionGuards = {
  canInspectOwnerApproval: () => true,
  canConfirmContractorSource: () => false,
  canConfirmManual: candidate => candidate.status === 'MANUAL_REPORTED',
  canCloseManualAsUnpaid: candidate => candidate.status === 'MANUAL_REPORTED',
  review: id => id === waitingReview.id ? waitingReview : undefined
};

describe('«Решить» list on the bank page', () => {
  let fixture: ComponentFixture<BankAttentionComponent>;
  let component: BankAttentionComponent;
  let http: HttpTestingController;
  let host: HTMLElement;
  let actions: BankAttentionActionEvent[];
  let loaded: Array<BankAttention | null>;

  const respond = (body: Partial<BankAttention>) => {
    http.expectOne(request => request.url.endsWith('/api/admin/payments/attention'))
      .flush({ items: [], truncated: false, checkedAt: new Date().toISOString(), autoConfirming: [], ...body });
    fixture.detectChanges();
  };
  const buttons = (root: ParentNode = host) =>
    Array.from(root.querySelectorAll<HTMLButtonElement>('.attention-action')).map(button => button.textContent!.trim());

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(BankAttentionComponent);
    component = fixture.componentInstance;
    fixture.componentRef.setInput('guards', guards);
    actions = [];
    loaded = [];
    component.action.subscribe(event => actions.push(event));
    component.loaded.subscribe(value => loaded.push(value));
    host = fixture.nativeElement as HTMLElement;
    fixture.detectChanges();
  });

  afterEach(() => {
    fixture.destroy();
    http.verify();
  });

  it('shows whose money, how much, to whom and the buttons the journal allows, right in the card', () => {
    respond({ items: [item()] });

    const card = host.querySelector<HTMLElement>('.attention-item')!;
    expect(card.querySelector('.attention-head strong')!.textContent).toContain('Мир тентов · 2 000 ₽');
    expect(card.querySelector('.attention-wait')!.textContent!.trim()).toBe('ждёт 1 дн.');
    expect(card.querySelector('.attention-meta')!.textContent).toContain('Клиент сообщил об оплате');
    expect(card.querySelector('.attention-meta')!.textContent).toContain('заказ №21129');
    expect(card.querySelector('.attention-route')!.textContent).toContain('Перевод по телефону → Вика Ц.');
    expect(card.textContent).not.toMatch(/получатель №|Платёж №/);
    expect(buttons(card)).toEqual(['Подтвердить оплату', 'Платежа нет', 'В журнале']);
    expect(host.querySelector('.attention-count')!.textContent!.trim()).toBe('1');
    expect(loaded).toHaveLength(1);
    expect(loaded[0]!.items).toHaveLength(1);
  });

  it('tells in the card what is known about the receipt: the file the client sent, or that the chat has none', () => {
    respond({ items: [
      item({ orderId: 1, link: link({ receipt: { kind: 'CLIENT_FILE', fileAt: '2026-11-28T12:40:00', platform: 'WHATSAPP' } }) }),
      item({ orderId: 2, link: link({ receipt: { kind: 'CLIENT_NO_FILE' } }) }),
      item({ orderId: 3, kind: 'LINK_RECONCILIATION', link: link({ receipt: { kind: 'BANK_EMAIL', email: 'client@example.ru' } }) })
    ] });

    const lines = Array.from(host.querySelectorAll<HTMLElement>('.attention-item')).map(card => card.querySelector<HTMLElement>('.attention-receipt'));
    expect(lines[0]!.textContent).toContain('Клиент прислал файл в чат: 28.11 12:40 · WhatsApp');
    expect(lines[0]!.classList.contains('receipt-quiet')).toBe(false);
    expect(lines[0]!.title).toContain('проверьте, чек ли это');
    expect(lines[1]!.textContent).toContain('Файлов от клиента в чате нет');
    expect(lines[1]!.classList.contains('receipt-quiet')).toBe(true);
    expect(lines[2]!.textContent).toContain('Чек клиенту отправляет банк: client@example.ru');
  });

  it('adds no receipt line when nothing is known, the payment row is gone, or the row confirms itself', () => {
    respond({
      items: [item({ orderId: 1 }), item({ orderId: 2, link: null }), item({ orderId: 3, link: link({ receipt: { kind: 'SOMETHING_NEW' } }) })],
      autoConfirming: [item({ kind: 'AUTO_CONFIRMING', reviewId: 300, deadlineAt: inHours(22),
        link: link({ id: 9381, receipt: { kind: 'CLIENT_FILE', fileAt: '2026-11-28T12:40:00', platform: 'MAX' } }) })]
    });

    expect(host.querySelectorAll('.attention-item')).toHaveLength(3);
    expect(host.querySelector('.attention-receipt')).toBeNull();
    expect(host.textContent).not.toMatch(/Чек ожидает|Чек отмечен/);
  });

  it('reports the pressed button with its entry and the element to return focus to', () => {
    respond({ items: [item()] });
    const close = Array.from(host.querySelectorAll<HTMLButtonElement>('.attention-action'))
      .find(button => button.textContent!.trim() === 'Платежа нет')!;

    close.click();

    expect(actions).toHaveLength(1);
    expect(actions[0].key).toBe('closeUnpaid');
    expect(actions[0].item.paymentLinkId).toBe(9386);
    expect(actions[0].trigger).toBe(close);
  });

  it('keeps the buttons still while the page performs an action', () => {
    respond({ items: [item()] });
    fixture.componentRef.setInput('busy', true);
    fixture.detectChanges();

    const all = Array.from(host.querySelectorAll<HTMLButtonElement>('.attention-action'));
    expect(all.every(button => button.disabled)).toBe(true);
    component.act(component.items()[0], 'confirmManual', new Event('click'));
    expect(actions).toEqual([]);
  });

  it('offers only the journal for an entry whose payment row is gone, and nothing without guards', () => {
    respond({ items: [item({ link: null })] });
    expect(buttons()).toEqual(['В журнале']);

    fixture.componentRef.setInput('guards', null);
    component.items.set([item()]);
    fixture.detectChanges();
    expect(buttons()).toEqual(['В журнале']);
  });

  it('marks a matter older than three days and filters by kind only when several kinds wait', () => {
    respond({ items: [item({ since: hoursAgo(24 * 14), kind: 'OWNER_APPROVAL', approvalId: 45, title: 'Запрос владельцу: подтвердить поступление' })] });
    expect(host.querySelector('.attention-item')!.classList).toContain('attention-old');
    expect(host.querySelector('.attention-wait')!.textContent!.trim()).toBe('ждёт 14 дн.');
    expect(host.querySelector('.attention-groups')).toBeNull();

    component.items.set([
      item({ kind: 'OWNER_APPROVAL', approvalId: 45 }),
      item({ paymentLinkId: 9390, orderId: 27474 }),
      item({ kind: 'LINK_RECONCILIATION', paymentLinkId: 9391, orderId: 27475 })
    ]);
    fixture.detectChanges();
    const chips = Array.from(host.querySelectorAll<HTMLButtonElement>('.attention-group'));
    expect(chips.map(chip => chip.textContent!.replace(/\s+/g, ' ').trim())).toEqual(['Все 3', 'Сверить 2', 'Владельцу 1']);

    chips[2].click();
    fixture.detectChanges();
    expect(host.querySelectorAll('.attention-item')).toHaveLength(1);
    expect(chips[2].getAttribute('aria-pressed')).toBe('true');
  });

  it('returns to «Все» when the chosen kind has no entries after a reload', () => {
    respond({ items: [item({ kind: 'OWNER_APPROVAL', approvalId: 45 }), item()] });
    component.setFilter('owner');
    component.load();
    respond({ items: [item()] });

    expect(component.filter()).toBe('all');
    expect(host.querySelectorAll('.attention-item')).toHaveLength(1);
  });

  it('keeps self-confirming payments apart, closed, and never counts them as a decision', () => {
    respond({
      items: [],
      autoConfirming: [item({
        kind: 'AUTO_CONFIRMING', title: 'Оплата отмечена', detail: '', reviewId: 300, orderId: 27987,
        companyTitle: 'Счастье есть', amountKopecks: 100_000, since: hoursAgo(2), deadlineAt: inHours(22),
        link: link({ id: 9381, orderId: 27987, manualRecipientName: 'Наталья С.', status: 'CONFIRMED' })
      })]
    });

    expect(host.querySelector('.attention-count')!.textContent!.trim()).toBe('0');
    expect(host.querySelector('.attention-done')!.textContent).toContain('ничего не ждёт решения');
    const auto = host.querySelector<HTMLDetailsElement>('.attention-auto')!;
    expect(auto.open).toBe(false);
    expect(auto.querySelector('summary')!.textContent).toContain('Подтвердятся сами: 1 оплата');
    expect(auto.querySelector('summary')!.textContent).toMatch(/ближайшая через 2[12] ч/);
    const row = auto.querySelector<HTMLElement>('.auto-item')!;
    expect(row.textContent).toContain('Счастье есть · 1 000 ₽');
    expect(row.textContent).toContain('Наталья С.');
    expect(row.classList).not.toContain('auto-note');
    expect(buttons(row)).toEqual(['Деньги поступили', 'Платежа нет', 'В журнале']);
  });

  it('opens the self-confirming block when the server attached a remark to a row', () => {
    respond({
      autoConfirming: [item({
        kind: 'AUTO_CONFIRMING', title: 'Отметка оплаты ещё не завершена', detail: 'Telegram недоступен',
        reviewId: 301, deadlineAt: inHours(24)
      })]
    });

    const auto = host.querySelector<HTMLDetailsElement>('.attention-auto')!;
    expect(auto.open).toBe(true);
    expect(auto.querySelector('summary')!.textContent).toContain('с замечанием: 1');
    expect(auto.querySelector('.auto-item')!.classList).toContain('auto-note');
    expect(auto.querySelector('.attention-detail')!.textContent).toContain('Telegram недоступен');
  });

  it('shows the failure, reports it to the page and keeps the last list', () => {
    respond({ items: [item()] });
    component.load();
    http.expectOne(request => request.url.endsWith('/api/admin/payments/attention'))
      .flush({ detail: 'Сервис временно недоступен' }, { status: 503, statusText: 'Unavailable' });
    fixture.detectChanges();

    expect(host.querySelector('[role="alert"]')!.textContent).toContain('Сервис временно недоступен');
    expect(host.querySelectorAll('.attention-item')).toHaveLength(1);
    expect(loaded.at(-1)).toBeNull();
  });

  it('collapses a long list to ten entries with a way to see all', () => {
    respond({ items: Array.from({ length: 13 }, (_, index) => item({ paymentLinkId: 9000 + index, orderId: 21000 + index })) });
    expect(host.querySelectorAll('.attention-item')).toHaveLength(10);

    host.querySelector<HTMLButtonElement>('.attention-more')!.click();
    fixture.detectChanges();
    expect(host.querySelectorAll('.attention-item')).toHaveLength(13);
  });
});
