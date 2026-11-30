import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed, type ComponentFixture } from '@angular/core/testing';
import type { SpecialistPaymentReview, SpecialistPaymentReviewStatus } from '../../../core/payments.api';
import { SpecialistPaymentReviewsComponent } from './specialist-payment-reviews.component';

const review = (id: number, status: SpecialistPaymentReviewStatus, patch: Partial<SpecialistPaymentReview> = {}): SpecialistPaymentReview => ({
  id, orderId: 21000 + id, paymentLinkId: 9000 + id, amountKopecks: 200_000, recipientUserId: 22, status,
  requestedAt: '2026-11-29T18:02:00', notifiedAt: '2026-11-29T18:02:05', deadlineAt: '2026-11-30T18:02:00',
  lastError: null, retryNotificationAllowed: false, creditedAt: '2026-11-29T18:02:01', ...patch
});

describe('manual payment checks: list fallback and the reconciliation window', () => {
  let fixture: ComponentFixture<SpecialistPaymentReviewsComponent>;
  let component: SpecialistPaymentReviewsComponent;
  let http: HttpTestingController;
  let host: HTMLElement;
  let paymentChanged: number;
  const listUrl = (url: string) => /\/specialist-payment-reviews$|\/payment-reviews$|reviews$/.test(url);

  const flushList = (reviews: SpecialistPaymentReview[]) => {
    http.expectOne(request => request.method === 'GET' && listUrl(request.url)).flush(reviews);
    fixture.detectChanges();
  };
  const field = <T extends HTMLElement>(selector: string) => document.querySelector<T>(selector)!;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(SpecialistPaymentReviewsComponent);
    component = fixture.componentInstance;
    host = fixture.nativeElement as HTMLElement;
    paymentChanged = 0;
    component.paymentChanged.subscribe(() => paymentChanged += 1);
    document.body.appendChild(host);
    fixture.detectChanges();
  });

  afterEach(() => {
    vi.restoreAllMocks();
    fixture.destroy();
    host.remove();
    http.verify();
  });

  it('lists nothing while «Решить» loads or shows every open check itself', () => {
    flushList([review(1, 'WAITING'), review(2, 'DISPUTED')]);
    fixture.componentRef.setInput('covered', 'all');
    fixture.detectChanges();
    expect(host.querySelector('.specialist-reviews')).toBeNull();

    fixture.componentRef.setInput('covered', new Set([1, 2]));
    fixture.detectChanges();
    expect(host.querySelector('.specialist-reviews')).toBeNull();
  });

  it('keeps every open check on the page when «Решить» could not be read', () => {
    flushList([review(1, 'WAITING'), review(2, 'DISPUTED')]);
    fixture.componentRef.setInput('covered', null);
    fixture.detectChanges();

    expect(host.querySelectorAll('.review-card')).toHaveLength(2);
    expect(host.querySelector('.review-card.review-disputed')!.textContent).toContain('Заказ №21002');
  });

  it('lists exactly the open checks «Решить» does not show', () => {
    flushList([review(1, 'WAITING'), review(2, 'DISPUTED'), review(3, 'SETTLING')]);
    fixture.componentRef.setInput('covered', new Set([1, 2]));
    fixture.detectChanges();

    const cards = host.querySelectorAll('.review-card');
    expect(cards).toHaveLength(1);
    expect(cards[0].textContent).toContain('Заказ №21003');
    expect(cards[0].textContent).toContain('Сверить состояние');
  });

  it('opens the window for a check that is not listed and names the payment the card named', () => {
    flushList([review(1, 'DISPUTED')]);
    fixture.componentRef.setInput('covered', new Set([1]));
    fixture.detectChanges();
    expect(document.querySelector('[role="dialog"]')).toBeNull();

    component.open(component.reviews()[0], 'received', 'Мир тентов · 2 000 ₽');
    fixture.detectChanges();

    const dialog = field<HTMLElement>('[role="dialog"][aria-labelledby="review-dialog-title"]');
    expect(dialog.getAttribute('aria-modal')).toBe('true');
    expect(dialog.querySelector('h2')!.textContent).toContain('Подтвердить поступление');
    expect(dialog.querySelector('.review-dialog-title small')!.textContent).toContain('Мир тентов · 2 000 ₽');
    expect(dialog.querySelector('input[name="receivedAmount"]')).not.toBeNull();
  });

  it('refuses to open a window the state of the check does not allow', () => {
    flushList([review(1, 'SETTLING'), review(2, 'PENDING_DELIVERY'), review(3, 'CONFIRMED')]);

    component.open(component.reviews()[0], 'received');
    component.open(component.reviews()[0], 'absent');
    component.open(component.reviews()[1], 'received');
    component.open(component.reviews()[2], 'absent');

    expect(component.editing()).toBeNull();
  });

  it('refuses a received sum that differs from the expected one, a missing basis and an unchecked statement', () => {
    const confirm = vi.spyOn(window, 'confirm').mockReturnValue(true);
    flushList([review(1, 'DISPUTED')]);
    component.open(component.reviews()[0], 'received');
    fixture.detectChanges();
    const submit = () => {
      field<HTMLFormElement>('.review-dialog-form').dispatchEvent(new Event('submit'));
      fixture.detectChanges();
    };

    submit();
    expect(field('.review-error').textContent).toContain('Проверьте выписку получателя');

    component.note.set('Выписка от 30.11, 10:15');
    submit();
    expect(field('.review-error').textContent).toContain('Проверьте выписку получателя');

    component.statementChecked.set(true);
    for (const wrong of ['', '1999', '2000.01', '20', 'две тысячи', '-2000']) {
      component.amount.set(wrong);
      submit();
      expect(field('.review-error').textContent, wrong).toContain('Введите точную сумму поступления');
    }

    component.note.set('x'.repeat(501));
    component.amount.set('2000');
    submit();
    expect(field('.review-error').textContent).toContain('Проверьте выписку получателя');

    expect(confirm).not.toHaveBeenCalled();
    http.expectNone(request => request.method !== 'GET');
  });

  it('sends nothing when the person declines the final confirmation', () => {
    vi.spyOn(window, 'confirm').mockReturnValue(false);
    flushList([review(1, 'DISPUTED')]);
    component.open(component.reviews()[0], 'received');
    component.amount.set('2000');
    component.note.set('Выписка от 30.11, 10:15');
    component.statementChecked.set(true);

    component.submit(component.reviews()[0]);

    http.expectNone(request => request.method !== 'GET');
    expect(component.editing()).not.toBeNull();
  });

  it('posts the exact sum once, closes the window, tells the page and reads the checks again', () => {
    const confirm = vi.spyOn(window, 'confirm').mockReturnValue(true);
    flushList([review(1, 'DISPUTED')]);
    component.open(component.reviews()[0], 'received');
    component.amount.set('2 000,00');
    component.note.set(' Выписка от 30.11, 10:15 ');
    component.statementChecked.set(true);

    component.submit(component.reviews()[0]);
    component.submit(component.reviews()[0]);

    const write = http.expectOne(request => request.method !== 'GET');
    expect(write.request.url).toContain('/1/');
    expect(write.request.body).toEqual({
      recipientStatementChecked: true, paymentReceived: true, receivedAmountKopecks: 200_000, note: 'Выписка от 30.11, 10:15'
    });
    expect(confirm.mock.calls[0][0]).toContain('Будет сохранён результат сверки');
    write.flush(review(1, 'CONFIRMED'));
    fixture.detectChanges();

    expect(component.editing()).toBeNull();
    expect(document.querySelector('[role="dialog"]')).toBeNull();
    expect(paymentChanged).toBe(1);
    flushList([]);
  });

  it('registers an absent payment without asking for a sum and says the mark is not undone by itself', () => {
    const confirm = vi.spyOn(window, 'confirm').mockReturnValue(true);
    flushList([review(1, 'WAITING')]);
    component.open(component.reviews()[0], 'absent');
    fixture.detectChanges();
    expect(document.querySelector('input[name="receivedAmount"]')).toBeNull();
    component.note.set('В выписке за 29–30.11 перевода нет');
    component.statementChecked.set(true);

    component.submit(component.reviews()[0]);

    expect(confirm.mock.calls[0][0]).toContain('Отметка оплаты не отменяется автоматически');
    const write = http.expectOne(request => request.method !== 'GET');
    expect(write.request.body).toEqual({
      recipientStatementChecked: true, paymentAbsent: true, note: 'В выписке за 29–30.11 перевода нет'
    });
    write.flush(review(1, 'DISPUTED'));
    flushList([review(1, 'DISPUTED')]);
  });

  it('keeps the window and the entered evidence when the server refuses', () => {
    vi.spyOn(window, 'confirm').mockReturnValue(true);
    flushList([review(1, 'DISPUTED')]);
    component.open(component.reviews()[0], 'received');
    component.amount.set('2000');
    component.note.set('Выписка от 30.11, 10:15');
    component.statementChecked.set(true);

    component.submit(component.reviews()[0]);
    http.expectOne(request => request.method !== 'GET')
      .flush({ detail: 'Проверка уже закрыта другим сотрудником' }, { status: 409, statusText: 'Conflict' });
    fixture.detectChanges();

    expect(field('[role="dialog"] .review-error').textContent).toContain('Проверка уже закрыта другим сотрудником');
    expect(component.note()).toBe('Выписка от 30.11, 10:15');
    expect(paymentChanged).toBe(0);
  });

  it('closes on Escape, returns the focus to the button that opened it and stays open while saving', () => {
    vi.spyOn(window, 'confirm').mockReturnValue(true);
    flushList([review(1, 'DISPUTED')]);
    const opener = document.createElement('button');
    document.body.appendChild(opener);
    component.open(component.reviews()[0], 'absent', '', opener);
    component.note.set('В выписке перевода нет');
    component.statementChecked.set(true);
    component.submit(component.reviews()[0]);

    document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
    expect(component.editing()).not.toBeNull();

    http.expectOne(request => request.method !== 'GET')
      .flush({ detail: 'Сервис недоступен' }, { status: 503, statusText: 'Unavailable' });
    document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
    expect(component.editing()).toBeNull();
    return Promise.resolve().then(() => {
      expect(document.activeElement).toBe(opener);
      opener.remove();
    });
  });

  it('shows the failure of an action started from a card even when no check is listed', () => {
    flushList([review(1, 'SETTLING')]);
    fixture.componentRef.setInput('covered', new Set([1]));
    component.reconcile(component.reviews()[0]);
    http.expectOne(request => request.method !== 'GET')
      .flush({ detail: 'Состояние платежа не определено' }, { status: 409, statusText: 'Conflict' });
    fixture.detectChanges();

    expect(host.querySelector('.specialist-reviews')).toBeNull();
    expect(host.querySelector('[role="alert"]')!.textContent).toContain('Состояние платежа не определено');
  });
});
