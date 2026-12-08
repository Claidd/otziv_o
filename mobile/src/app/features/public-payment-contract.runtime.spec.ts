import { TestBed } from '@angular/core/testing';
import { ActivatedRoute, Router, convertToParamMap } from '@angular/router';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { EMPTY, of } from 'rxjs';
import { PublicPayPage } from './public-pay.page';
import { MobileExternalLinkService } from '../shared/mobile-external-link.service';

const payment = (status = 'CREATED') => ({ token: 'A', companyTitle: '', filialTitle: '', serviceTitle: '', amount: 10, amountKopecks: 1000, description: '', status, expiresAt: null, payable: true, sbpBankSelectionSupported: false });

describe('public payment wire contract in a real mobile component', () => {
  let requests: HttpTestingController;
  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting(),
      { provide: Router, useValue: { events: EMPTY, url: '/pay/A' } },
      { provide: ActivatedRoute, useValue: { paramMap: of(convertToParamMap({ token: 'A' })) } },
      { provide: MobileExternalLinkService, useValue: {} }
    ] });
    TestBed.overrideComponent(PublicPayPage, { set: { template: '', imports: [] } });
    requests = TestBed.inject(HttpTestingController);
  });
  afterEach(() => requests.verify());
  it('does not dispatch either bank command for a future server payment state', () => {
    const fixture = TestBed.createComponent(PublicPayPage);
    const page = fixture.componentInstance;
    requests.expectOne('/api/payments/public/A?snapshot=true').flush(payment('FUTURE'));
    requests.expectOne('/api/payments/public/A').flush(payment('FUTURE'));
    page.email.set('payer@example.test'); page.offerConsent.set(true); page.privacyConsent.set(true); page.receiptConsent.set(true);
    expect(page.canSubmit()).toBe(false);
    page.submitSbp(); page.submitBankForm();
    expect(page.payment()?.status).toBe('FUTURE');
    requests.expectNone(request => request.method === 'POST');
    fixture.destroy();
  });
  it('clears cached payable data when a return refresh violates the wire contract', () => {
    const fixture = TestBed.createComponent(PublicPayPage);
    const page = fixture.componentInstance;
    requests.expectOne('/api/payments/public/A?snapshot=true').flush(payment());
    expect(page.payment()?.payable).toBe(true);
    page.onWindowFocus();
    requests.expectOne('/api/payments/public/A').flush({ ...payment(), payable: 'true' });
    expect(page.payment()).toBeNull();
    expect(page.canSubmit()).toBe(false);
    expect(page.error()).toContain('Данные платежа изменились');
    fixture.destroy();
  });
  it('shows the order while a slow bank check runs and prevents another payment after confirmation', () => {
    const fixture = TestBed.createComponent(PublicPayPage);
    const page = fixture.componentInstance;
    const pending = { ...payment('INITIATED'), companyTitle: 'Компания', payable: false };
    requests.expectOne('/api/payments/public/A?snapshot=true').flush(pending);
    const check = requests.expectOne('/api/payments/public/A');
    expect(page.loading()).toBe(false);
    expect(page.payment()?.amount).toBe(10);
    expect(page.refreshingPayment()).toBe(true);
    page.email.set('payer@example.test');
    page.offerConsent.set(true); page.privacyConsent.set(true); page.receiptConsent.set(true);
    expect(page.canSubmit()).toBe(false);
    page.onWindowFocus();
    requests.expectNone('/api/payments/public/A');
    check.flush({ ...pending, status: 'CONFIRMED' });
    expect(page.isPaymentComplete()).toBe(true);
    expect(page.refreshingPayment()).toBe(false);
    expect(page.canSubmit()).toBe(false);
    expect(page.email()).toBe('payer@example.test');
    requests.expectNone(request => request.method === 'POST');
    fixture.destroy();
  });
  it('keeps the order visible after an unsuccessful check and enables payment only after retry succeeds', () => {
    const fixture = TestBed.createComponent(PublicPayPage);
    const page = fixture.componentInstance;
    requests.expectOne('/api/payments/public/A?snapshot=true').flush({ ...payment(), payable: false });
    requests.expectOne('/api/payments/public/A').flush(null, { status: 503, statusText: 'Unavailable' });
    page.email.set('payer@example.test');
    page.offerConsent.set(true); page.privacyConsent.set(true); page.receiptConsent.set(true);
    expect(page.payment()?.amount).toBe(10);
    expect(page.statusCheckFailed()).toBe(true);
    expect(page.canSubmit()).toBe(false);
    page.refreshPayment();
    requests.expectOne('/api/payments/public/A').flush(payment());
    expect(page.statusCheckFailed()).toBe(false);
    expect(page.canSubmit()).toBe(true);
    fixture.destroy();
  });
  it('shows available manual transfer details directly from the snapshot', () => {
    const fixture = TestBed.createComponent(PublicPayPage);
    const page = fixture.componentInstance;
    requests.expectOne('/api/payments/public/A?snapshot=true').flush({
      ...payment('WAITING_MANUAL_PAYMENT'), paymentMethod: 'MANUAL_MOBILE_BANK', manualPhone: '+79990000000'
    });
    expect(page.payment()?.manualPhone).toBe('+79990000000');
    expect(page.refreshingPayment()).toBe(false);
    requests.expectNone('/api/payments/public/A');
    fixture.destroy();
  });
  it('adopts an updated refund status after displaying a locally confirmed payment', () => {
    const fixture = TestBed.createComponent(PublicPayPage);
    const page = fixture.componentInstance;
    requests.expectOne('/api/payments/public/A?snapshot=true').flush({ ...payment('CONFIRMED'), payable: false });
    expect(page.loading()).toBe(false);
    expect(page.isPaymentComplete()).toBe(true);
    requests.expectOne('/api/payments/public/A').flush({ ...payment('REFUNDED'), payable: false });
    expect(page.statusLabel()).toBe('Возврат средств');
    expect(page.canSubmit()).toBe(false);
    fixture.destroy();
  });
});
