import { decodePublicCommonInvoice, decodePublicPaymentInit, decodePublicSbpBanks } from '@otziv/client-common/public-payments';
import type { PublicCommonInvoiceResponseOutput, PublicPaymentInitRequestInput, PublicPaymentInitResponseOutput, PublicSbpBankResponseOutput } from '@otziv/client-common/client-api';
import type { PublicPaymentInitResponse, PublicCommonInvoiceOrder, PublicCommonInvoice, PublicSbpBank } from '@otziv/client-common/public-payments';
export type { PublicPaymentInitResponse, PublicCommonInvoiceOrder, PublicCommonInvoice, PublicSbpBank } from '@otziv/client-common/public-payments';
import { decodePublicPaymentLink } from '@otziv/client-common/billing-payments';
import type { PublicPaymentLink } from '@otziv/client-common/billing-payments';
export type { PublicPaymentLink } from '@otziv/client-common/billing-payments';
import { HttpClient, HttpContext, HttpParams } from '@angular/common/http';
import { Injectable } from '@angular/core';
import { map, Observable } from 'rxjs';
import { appEnvironment } from './app-environment';
import { SKIP_AUTH_REDIRECT_ON_401, SKIP_AUTH_TOKEN } from './auth-http-context';

export interface ManualReceiptEntry {
  id: number;
  orderId: number | null;
  invoiceId: number | null;
  amountKopecks: number;
  recipient: string;
  actor: string;
  reason: string;
  canAssignOwner: boolean;
  correction: 'REASSIGN' | 'VOID' | null;
  correctedBy: string | null;
  correctionReason: string | null;
}
export interface ManualReceiptCorrection {
  action: 'REASSIGN' | 'VOID';
  requestKey: string;
  recipientProfileId: number | null;
  owner: boolean;
  reason: string;
}

export interface ManagerPaymentLinkResponse {
  token: string;
  url: string;
  orderId?: number | null;
  amount: number;
  amountKopecks: number;
  status: string;
  paymentMethod?: PaymentMethod;
  expiresAt: string;
  instructionText?: string | null;
  copyText: string;
}

export interface AdminPaymentLinkResponse {
  id: number;
  token: string;
  publicUrl: string;
  orderId?: number | null;
  companyTitle: string;
  filialTitle: string;
  description: string;
  amount: number;
  amountKopecks: number;
  reservedAmountKopecks?: number | null;
  confirmedAmountKopecks?: number | null;
  status: string;
  paymentMethod?: PaymentMethod;
  paymentProfileCode?: string | null;
  paymentProfileName?: string | null;
  manualSource?: ManualPaymentSource | string | null;
  manualTaskId?: number | null;
  manualTaskTitle?: string | null;
  tbankTerminalKey?: string | null;
  tbankPaymentId?: string | null;
  tbankOrderId?: string | null;
  payerEmail?: string | null;
  paymentUrl?: string | null;
  manualPaymentType?: ManualPaymentType | string | null;
  manualPhone?: string | null;
  manualRecipientName?: string | null;
  specialistName?: string | null;
  manualBankName?: string | null;
  manualPaymentUrl?: string | null;
  manualPaymentButtonLabel?: string | null;
  manualComment?: string | null;
  manualReportedAt?: string | null;
  manualConfirmedBy?: string | null;
  manualConfirmedAt?: string | null;
  receiptStatus?: PaymentReceiptStatus | string | null;
  paymentSuccessNotifiedAt?: string | null;
  paymentSuccessNotificationError?: string | null;
  clientChatPlatform?: string | null;
  clientChatReady: boolean;
  clientChatWarning?: string | null;
  lastError?: string | null;
  createdAt: string;
  updatedAt: string;
  expiresAt: string;
  initiatedAt?: string | null;
  paidAt?: string | null;
  sbpQrCreatedAt?: string | null;
  archived: boolean;
  archivedAt?: string | null;
  archiveReason?: string | null;
  refundable: boolean;
  /** What is known about the receipt; absent for an archived row and when nothing is known. */
  receipt?: PaymentReceiptView | null;
}

/**
 * Receipt facts of a payment, never a proof of it. BANK_EMAIL: the bank sends the fiscal receipt to `email`.
 * CLIENT_FILE / CLIENT_NO_FILE: whether the recorded chat has a picture or document the client sent after the
 * requisites of a card transfer were issued.
 */
export interface PaymentReceiptView {
  kind: 'BANK_EMAIL' | 'CLIENT_FILE' | 'CLIENT_NO_FILE' | string;
  email?: string | null;
  fileAt?: string | null;
  platform?: string | null;
}

export interface CloseManualPaymentUnpaidRequest {
  recipientStatementChecked: true;
  paymentAbsent: true;
  note: string;
}

export type BankAttentionKind =
  | 'OWNER_APPROVAL' | 'SPECIALIST_REVIEW' | 'LINK_RECONCILIATION' | 'CLIENT_REPORTED' | 'AUTO_CONFIRMING';

/**
 * «Банк → Решить»: one payment matter. `link` is the live journal row of the payment (absent when it left the
 * live table), so the card shows the recipient and opens the same action windows as the journal.
 */
export interface BankAttentionItem {
  kind: BankAttentionKind;
  title: string;
  detail: string;
  orderId: number | null;
  companyTitle: string | null;
  orderStatus: string | null;
  paymentLinkId: number | null;
  approvalId: number | null;
  reviewId: number | null;
  amountKopecks: number | null;
  since: string | null;
  deadlineAt?: string | null;
  link?: AdminPaymentLinkResponse | null;
}

export interface BankAttention {
  items: BankAttentionItem[];
  truncated: boolean;
  checkedAt: string;
  /** Marked manual payments that confirm themselves at `deadlineAt`: information, never a decision. */
  autoConfirming?: BankAttentionItem[] | null;
}

export interface OwnerManualCardApproval {
  approvalId: number;
  orderId: number;
  paymentLinkId: number;
  status: 'PENDING' | 'CONFIRMED' | 'SUPERSEDED' | 'REVOKED';
  amountKopecks: number;
  requestedAt: string;
  requestedBy: string;
  revokedAt?: string | null;
  revokedBy?: string | null;
  revocationReason?: string | null;
}

export interface RevokePendingOwnerApprovalRequest {
  expectedOrderId: number;
  expectedPaymentLinkId: number;
  reason: string;
}

export interface RevokePendingOwnerApprovalResult {
  approvalId: number;
  orderId: number;
  paymentLinkId: number;
  status: 'REVOKED';
  alreadyRevoked: boolean;
}

export type SpecialistPaymentReviewStatus =
  | 'PENDING_DELIVERY' | 'WAITING' | 'SETTLING' | 'ADMIN_SETTLING'
  | 'DISPUTED' | 'CONFIRMED' | 'NEEDS_ATTENTION' | 'SUPERSEDED';

export interface SpecialistPaymentReview {
  id: number;
  orderId: number;
  paymentLinkId: number;
  amountKopecks: number;
  recipientUserId: number;
  status: SpecialistPaymentReviewStatus;
  requestedAt: string;
  notifiedAt: string | null;
  deadlineAt: string;
  lastError: string | null;
  retryNotificationAllowed: boolean;
  creditedAt?: string | null;
  confirmationBasis?: string | null;
}

export interface SpecialistPaymentAbsentRequest {
  recipientStatementChecked: true;
  paymentAbsent: true;
  note: string;
}

export interface SpecialistPaymentVerifyRequest {
  recipientStatementChecked: true;
  paymentReceived: true;
  receivedAmountKopecks: number;
  note: string;
}

export interface ContractorPaymentSourceConfirmationRequest {
  recipientStatementChecked: true;
  paymentReceived: true;
  confirmedTotalKopecks: number;
  effectiveAt?: string | null;
  reason: string;
}

export type PaymentLinkListSource = 'LIVE' | 'ARCHIVE';

export interface AdminPaymentLinkSummaryResponse {
  totalElements: number;
  totalAmount: number;
  totalAmountKopecks: number;
  paid: number;
  manualPending: number;
  confirmed: number;
  notificationsSent: number;
  notificationErrors: number;
  refundable: number;
  refunded: number;
  rejected: number;
  receiptPending: number;
  receiptOverdue: number;
  /** Journal filter counts by the same rules as the lists; absent on servers before 2026-11-24. */
  active?: number;
  created?: number;
  manual?: number;
  failed?: number;
}

export interface AdminPaymentLinksPageResponse {
  items: AdminPaymentLinkResponse[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
  source: PaymentLinkListSource | string;
  summary: AdminPaymentLinkSummaryResponse;
}

export interface PaymentLinkArchiveRunResponse {
  eligible: number;
  archived: number;
  deleted: number;
  dryRun: boolean;
  reason: string;
}

export interface PaymentProfileResponse {
  id: number;
  code: string;
  provider: string;
  name: string;
  terminalKey: string;
  passwordEnvKey?: string | null;
  enabled: boolean;
  operational?: boolean | null;
  defaultProfile: boolean;
  testMode: boolean;
  hasPassword: boolean;
  paymentPolicy: PaymentPolicy;
  manualPaymentType?: ManualPaymentType | string | null;
  manualPhone?: string | null;
  manualRecipientName?: string | null;
  manualBankName?: string | null;
  manualPaymentUrl?: string | null;
  manualPaymentUrlConfigured?: boolean;
  manualPaymentButtonLabel?: string | null;
  manualComment?: string | null;
  manualMonthlySoftLimitKopecks?: number | null;
  manualMonthlyHardLimitKopecks?: number | null;
  manualMonthlyUsedKopecks: number;
  manualMonthlyConfirmedKopecks: number;
  manualMonthlyPendingAmountKopecks: number;
  manualMonthlyPendingCount: number;
}

export interface ManagerPaymentProfileResponse {
  managerId: number;
  managerTitle: string;
  username: string;
  paymentProfileId?: number | null;
  paymentProfileName?: string | null;
}

export interface TbankPaymentProfilesResponse {
  profiles: PaymentProfileResponse[];
  managers: ManagerPaymentProfileResponse[];
}

export type BankPaymentProfilesResponse = TbankPaymentProfilesResponse;

export type TbankRuntimeMode = 'TEST' | 'LIVE';
export type PaymentInstructionSource = 'MANAGER_TEXT' | 'TBANK_LINK' | 'BANK_LINK' | 'TOCHKA_LINK';
export type TbankPaymentPageMode = 'SBP_PRIMARY' | 'BANK_PRIMARY' | 'SBP_PAY_ONLY' | 'SBP_ONLY' | 'BANK_ONLY';
export type PaymentPolicy = 'T_BANK_ONLY' | 'MANUAL_UNTIL_LIMIT_THEN_TBANK';
export type PaymentMethod = 'BANK_FORM' | 'SBP_QR' | 'MANUAL_MOBILE_BANK' | 'MANUAL_EXTERNAL_LINK' | string;
export type PaymentReceiptStatus = 'PENDING' | 'MARKED' | 'LEGACY_NOT_REQUIRED';
export type ManualPaymentSource = 'PROFILE_MONTHLY_LIMIT' | 'MANUAL_TASK' | 'CONTRACTOR_PAYMENT_PROFILE';
export type ManualPaymentType = 'MOBILE_BANK' | 'EXTERNAL_LINK';
export type ManualPaymentTaskStatus = 'ACTIVE' | 'PAUSED' | 'COMPLETED' | 'CANCELED';
export type ManualPaymentTaskAccountingTargetKind =
  | 'UNRESOLVED'
  | 'EXTERNAL_TASK'
  | 'OWNER'
  | 'SPECIALIST'
  | 'MANAGER';

export interface ManualPaymentTaskAccountingTargetOption {
  key: string;
  kind: ManualPaymentTaskAccountingTargetKind;
  profileId?: number | null;
  userId?: number | null;
  role?: 'SPECIALIST' | 'MANAGER' | null;
  label: string;
  enabled: boolean;
  currentAvailableKopecks?: number | null;
  projectedOverrunKopecks?: number | null;
  overrunAcknowledgementRequired: boolean;
  recommended?: boolean | null;
}

export interface ManualPaymentTaskResponse {
  id: number;
  managerId?: number | null;
  managerTitle: string;
  username: string;
  paymentProfileId?: number | null;
  paymentProfileName: string;
  status: ManualPaymentTaskStatus | string;
  manualPaymentType?: ManualPaymentType | string | null;
  manualPhone?: string | null;
  manualRecipientName?: string | null;
  manualBankName?: string | null;
  manualPaymentUrl?: string | null;
  manualPaymentButtonLabel?: string | null;
  targetAmountKopecks: number;
  reservedAmountKopecks: number;
  confirmedAmountKopecks: number;
  pendingAmountKopecks: number;
  remainingAmountKopecks: number;
  pendingCount: number;
  comment?: string | null;
  createdAt?: string | null;
  updatedAt?: string | null;
  completedAt?: string | null;
  routable: boolean;
  accountingTargetKind?: ManualPaymentTaskAccountingTargetKind | null;
  accountingTargetProfileId?: number | null;
  accountingTargetLabel?: string | null;
  accountingTargetResolved?: boolean;
  generation?: number;
  rowVersion?: number | null;
  targetCurrentAvailableKopecks?: number | null;
  targetProjectedOverrunKopecks?: number | null;
  accountingTargetOverrunAcknowledged?: boolean;
  accountingTargetOverrunAcknowledgedAt?: string | null;
  accountingTargetOverrunAcknowledgedBy?: string | null;
}

export interface ManualPaymentRecipientMonthlySummaryItem {
  manualRecipientName: string;
  manualPhone?: string | null;
  manualPaymentUrl?: string | null;
  manualPaymentButtonLabel?: string | null;
  paymentProfileName?: string | null;
  manualSource?: ManualPaymentSource | string | null;
  manualPaymentType?: ManualPaymentType | string | null;
  accountingRecipientKey?: string | null;
  accountingRecipientLabel?: string | null;
  accountingDestinationKind?: 'OWNER' | 'CONTRACTOR_PROFILE' | 'MANUAL_PAYMENT_TASK' | string | null;
  accountingRecipientType?: 'SPECIALIST' | 'MANAGER' | 'OWNER' | string | null;
  accountingRecipientProfileId?: number | null;
  manualPaymentTaskId?: number | null;
  manualPaymentTaskGeneration?: number | null;
  manualPaymentTaskTargetKind?: ManualPaymentTaskAccountingTargetKind | string | null;
  attributionKnown?: boolean;
  paymentCount: number;
  amountKopecks: number;
  firstConfirmedAt?: string | null;
  lastConfirmedAt?: string | null;
}

export interface ManualPaymentRecipientMonthlySummaryResponse {
  month: string;
  from: string;
  toExclusive: string;
  totalRecipients: number;
  totalPayments: number;
  totalAmountKopecks: number;
  totalAmount: number;
  items: ManualPaymentRecipientMonthlySummaryItem[];
}

export interface CreateManualPaymentTaskRequest {
  operationKey: string;
  managerId?: number | null;
  manualPaymentType?: ManualPaymentType | string | null;
  manualPhone?: string | null;
  manualRecipientName?: string | null;
  manualBankName?: string | null;
  manualPaymentUrl?: string | null;
  manualPaymentButtonLabel?: string | null;
  targetAmountKopecks: number;
  comment?: string | null;
  accountingTargetKind: ManualPaymentTaskAccountingTargetKind;
  accountingTargetProfileId?: number | null;
  accountingTargetOverrunAcknowledged: boolean;
}

export interface UpdateManualPaymentTaskRequest {
  manualPaymentType?: ManualPaymentType | string | null;
  manualPhone?: string | null;
  manualRecipientName?: string | null;
  manualBankName?: string | null;
  manualPaymentUrl?: string | null;
  manualPaymentButtonLabel?: string | null;
  targetAmountKopecks: number;
  comment?: string | null;
  manualPaymentUrlReplacementConfirmed?: boolean;
  accountingTargetKind: ManualPaymentTaskAccountingTargetKind;
  accountingTargetProfileId?: number | null;
  accountingTargetOverrunAcknowledged: boolean;
  expectedGeneration: number | null;
}

export interface TbankRuntimeSettings {
  runtimeMode: TbankRuntimeMode;
  testMode: boolean;
  tbankEnabled: boolean;
  paymentLinksEnabled: boolean;
  managerUiEnabled: boolean;
  applyConfirmedPayments: boolean;
  paymentInstructionSource: PaymentInstructionSource;
  clientTbankEnabled: boolean;
  paymentPageMode: TbankPaymentPageMode;
  tpayEnabled: boolean;
  sberpayEnabled: boolean;
  mirpayEnabled: boolean;
}

export interface UpdateTbankRuntimeSettingsRequest {
  runtimeMode?: TbankRuntimeMode;
  tbankEnabled?: boolean;
  paymentLinksEnabled?: boolean;
  managerUiEnabled?: boolean;
  applyConfirmedPayments?: boolean;
  paymentInstructionSource?: PaymentInstructionSource;
  paymentPageMode?: TbankPaymentPageMode;
  tpayEnabled?: boolean;
  sberpayEnabled?: boolean;
  mirpayEnabled?: boolean;
}

export interface ManagerPaymentProfileAssignmentRequest {
  managerId: number;
  paymentProfileId?: number | null;
}

export interface PaymentProfilePolicyRequest {
  profileId: number;
  paymentPolicy: PaymentPolicy;
  manualPaymentType?: ManualPaymentType | string | null;
  manualPhone?: string | null;
  manualRecipientName?: string | null;
  manualBankName?: string | null;
  manualPaymentUrl?: string | null;
  manualPaymentButtonLabel?: string | null;
  manualComment?: string | null;
  manualMonthlySoftLimitKopecks?: number | null;
  manualMonthlyHardLimitKopecks?: number | null;
  manualPaymentUrlReplacementConfirmed?: boolean;
}

export interface TbankPaymentStatus {
  enabled: boolean;
  paymentLinksEnabled: boolean;
  managerUiEnabled: boolean;
  applyConfirmedPayments: boolean;
  hasCredentials: boolean;
  testMode: boolean;
  runtimeMode: TbankRuntimeMode;
  baseUrl: string;
  publicBaseUrl: string;
  notificationUrl: string;
  successUrl: string;
  failUrl: string;
}

@Injectable({ providedIn: 'root' })
export class PaymentsApi {
  private readonly publicContext = new HttpContext()
    .set(SKIP_AUTH_REDIRECT_ON_401, true)
    .set(SKIP_AUTH_TOKEN, true);

  constructor(private readonly http: HttpClient) {}

  getOwnerApprovalForPaymentLink(paymentLinkId: number): Observable<OwnerManualCardApproval> {
    return this.http.get<OwnerManualCardApproval>(
      `${appEnvironment.apiBaseUrl}/api/admin/payments/owner-approvals/by-payment-link/${paymentLinkId}`
    );
  }

  revokePendingOwnerApproval(
    approvalId: number,
    request: RevokePendingOwnerApprovalRequest
  ): Observable<RevokePendingOwnerApprovalResult> {
    return this.http.post<RevokePendingOwnerApprovalResult>(
      `${appEnvironment.apiBaseUrl}/api/admin/payments/owner-approvals/${approvalId}/revoke-pending`,
      request
    );
  }

  getManualReceipts(target: number, invoice: boolean) {
    return this.http.get<ManualReceiptEntry[]>(`${appEnvironment.apiBaseUrl}/api/admin/payments/manual-receipts`, { params: { target, invoice } });
  }

  getCorrectionRecipients() {
    return this.http.get<{ id: number; name: string }[]>(`${appEnvironment.apiBaseUrl}/api/admin/payments/manual-receipts/recipients`);
  }

  correctManualReceipt(id: number, request: ManualReceiptCorrection) {
    return this.http.post<void>(`${appEnvironment.apiBaseUrl}/api/admin/payments/manual-receipts/${id}/correction`, request);
  }

  getBankAttention(): Observable<BankAttention> {
    return this.http.get<BankAttention>(`${appEnvironment.apiBaseUrl}/api/admin/payments/attention`);
  }

  getSpecialistPaymentReviews(): Observable<SpecialistPaymentReview[]> {
    return this.http.get<SpecialistPaymentReview[]>(
      `${appEnvironment.apiBaseUrl}/api/admin/payments/specialist-reviews`
    );
  }

  retrySpecialistPaymentNotification(id: number): Observable<SpecialistPaymentReview> {
    return this.http.post<SpecialistPaymentReview>(
      `${appEnvironment.apiBaseUrl}/api/admin/payments/specialist-reviews/${id}/retry-notification`, {}
    );
  }

  reconcileSpecialistPaymentReview(id: number): Observable<SpecialistPaymentReview> {
    return this.http.post<SpecialistPaymentReview>(
      `${appEnvironment.apiBaseUrl}/api/admin/payments/specialist-reviews/${id}/reconcile`, {}
    );
  }

  markSpecialistPaymentAbsent(id: number, request: SpecialistPaymentAbsentRequest): Observable<SpecialistPaymentReview> {
    return this.http.post<SpecialistPaymentReview>(
      `${appEnvironment.apiBaseUrl}/api/admin/payments/specialist-reviews/${id}/mark-absent`, request
    );
  }

  verifySpecialistPaymentReceived(id: number, request: SpecialistPaymentVerifyRequest): Observable<SpecialistPaymentReview> {
    return this.http.post<SpecialistPaymentReview>(
      `${appEnvironment.apiBaseUrl}/api/admin/payments/specialist-reviews/${id}/verify-received`, request
    );
  }

  getPublicPaymentLink(token: string, snapshot = false): Observable<PublicPaymentLink> {
    return this.http.get<unknown>(
      `${appEnvironment.apiBaseUrl}/api/payments/public/${encodeURIComponent(token)}`,
      { context: this.publicContext, params: snapshot ? { snapshot: true } : undefined }
    ).pipe(map(decodePublicPaymentLink));
  }

  getPublicCommonInvoice(token: string): Observable<PublicCommonInvoice> {
    return this.http.get<PublicCommonInvoiceResponseOutput>(
      `${appEnvironment.apiBaseUrl}/api/payments/public/group/${encodeURIComponent(token)}`,
      { context: this.publicContext }
    ).pipe(map(decodePublicCommonInvoice));
  }

  initPublicPayment(
    token: string,
    email: string,
    offerConsent: boolean,
    privacyConsent: boolean,
    receiptConsent: boolean
  ): Observable<PublicPaymentInitResponse> {
    return this.http.post<PublicPaymentInitResponseOutput>(
      `${appEnvironment.apiBaseUrl}/api/payments/public/${encodeURIComponent(token)}/init`,
      { email, offerConsent, privacyConsent, receiptConsent } satisfies PublicPaymentInitRequestInput,
      { context: this.publicContext }
    ).pipe(map(decodePublicPaymentInit));
  }

  initPublicCommonInvoicePayment(
    token: string,
    email: string,
    offerConsent: boolean,
    privacyConsent: boolean,
    receiptConsent: boolean
  ): Observable<PublicPaymentInitResponse> {
    return this.http.post<PublicPaymentInitResponseOutput>(
      `${appEnvironment.apiBaseUrl}/api/payments/public/group/${encodeURIComponent(token)}/init`,
      { email, offerConsent, privacyConsent, receiptConsent } satisfies PublicPaymentInitRequestInput,
      { context: this.publicContext }
    ).pipe(map(decodePublicPaymentInit));
  }

  initPublicSbpPayment(
    token: string,
    email: string,
    offerConsent: boolean,
    privacyConsent: boolean,
    receiptConsent: boolean,
    sbpBankId?: string | null
  ): Observable<PublicPaymentInitResponse> {
    return this.http.post<PublicPaymentInitResponseOutput>(
      `${appEnvironment.apiBaseUrl}/api/payments/public/${encodeURIComponent(token)}/sbp`,
      { email, offerConsent, privacyConsent, receiptConsent, sbpBankId } satisfies PublicPaymentInitRequestInput,
      { context: this.publicContext }
    ).pipe(map(decodePublicPaymentInit));
  }

  getPublicSbpBanks(token: string): Observable<PublicSbpBank[]> {
    return this.http.get<PublicSbpBankResponseOutput[]>(
      `${appEnvironment.apiBaseUrl}/api/payments/public/${encodeURIComponent(token)}/sbp/banks`,
      { context: this.publicContext }
    ).pipe(map(decodePublicSbpBanks));
  }

  getTbankStatus(): Observable<TbankPaymentStatus> {
    return this.http.get<TbankPaymentStatus>(
      `${appEnvironment.apiBaseUrl}/api/admin/payments/tbank-status`
    );
  }

  createOrderPaymentLink(orderId: number): Observable<ManagerPaymentLinkResponse> {
    return this.http.post<ManagerPaymentLinkResponse>(
      `${appEnvironment.apiBaseUrl}/api/manager/orders/${orderId}/payment-link`,
      {}
    );
  }

  getAdminTbankPaymentLinks(params?: {
    page?: number;
    size?: number;
    status?: string;
    search?: string;
    source?: PaymentLinkListSource;
    sortDirection?: 'asc' | 'desc';
    from?: string;
    to?: string;
  }): Observable<AdminPaymentLinksPageResponse> {
    let httpParams = new HttpParams();
    if (params) {
      Object.entries(params).forEach(([key, value]) => {
        if (value !== undefined && value !== null && String(value).trim() !== '') {
          httpParams = httpParams.set(key, String(value));
        }
      });
    }
    return this.http.get<AdminPaymentLinksPageResponse>(
      `${appEnvironment.apiBaseUrl}/api/admin/payments/tbank-links`,
      { params: httpParams }
    );
  }

  runAdminPaymentLinkArchive(dryRun: boolean, batchSize?: number): Observable<PaymentLinkArchiveRunResponse> {
    let params = new HttpParams().set('dryRun', String(dryRun));
    if (batchSize != null && Number.isFinite(batchSize) && batchSize > 0) {
      params = params.set('batchSize', String(batchSize));
    }
    return this.http.post<PaymentLinkArchiveRunResponse>(
      `${appEnvironment.apiBaseUrl}/api/admin/payments/tbank-links/archive/run`,
      {},
      { params }
    );
  }

  cancelAdminTbankPaymentLink(linkId: number): Observable<AdminPaymentLinkResponse> {
    return this.http.post<AdminPaymentLinkResponse>(
      `${appEnvironment.apiBaseUrl}/api/admin/payments/tbank-links/${linkId}/cancel`,
      {}
    );
  }

  confirmAdminManualPaymentLink(linkId: number): Observable<AdminPaymentLinkResponse> {
    return this.http.post<AdminPaymentLinkResponse>(
      `${appEnvironment.apiBaseUrl}/api/admin/payments/manual-links/${linkId}/confirm`,
      {}
    );
  }

  confirmAdminContractorPaymentSource(
    linkId: number,
    request: ContractorPaymentSourceConfirmationRequest
  ): Observable<AdminPaymentLinkResponse> {
    return this.http.post<AdminPaymentLinkResponse>(
      `${appEnvironment.apiBaseUrl}/api/admin/payments/manual-links/${linkId}/contractor-confirmation`,
      request
    );
  }

  closeAdminManualPaymentLinkAsUnpaid(
    linkId: number,
    request: CloseManualPaymentUnpaidRequest
  ): Observable<AdminPaymentLinkResponse> {
    return this.http.post<AdminPaymentLinkResponse>(
      `${appEnvironment.apiBaseUrl}/api/admin/payments/manual-links/${linkId}/close-unpaid`,
      request
    );
  }

  getAdminBankPaymentProfiles(): Observable<BankPaymentProfilesResponse> {
    return this.http.get<BankPaymentProfilesResponse>(
      `${appEnvironment.apiBaseUrl}/api/admin/payments/bank-profiles`
    );
  }

  getAdminTbankRuntimeSettings(): Observable<TbankRuntimeSettings> {
    return this.http.get<TbankRuntimeSettings>(
      `${appEnvironment.apiBaseUrl}/api/admin/payments/tbank-runtime-settings`
    );
  }

  updateAdminTbankRuntimeSettings(
    request: UpdateTbankRuntimeSettingsRequest
  ): Observable<TbankRuntimeSettings> {
    return this.http.put<TbankRuntimeSettings>(
      `${appEnvironment.apiBaseUrl}/api/admin/payments/tbank-runtime-settings`,
      request
    );
  }

  updateAdminBankPaymentProfileAssignments(
    assignments: ManagerPaymentProfileAssignmentRequest[]
  ): Observable<BankPaymentProfilesResponse> {
    return this.http.put<BankPaymentProfilesResponse>(
      `${appEnvironment.apiBaseUrl}/api/admin/payments/bank-profiles/manager-assignments`,
      { assignments }
    );
  }

  updateAdminBankPaymentProfilePolicies(
    profiles: PaymentProfilePolicyRequest[]
  ): Observable<BankPaymentProfilesResponse> {
    return this.http.put<BankPaymentProfilesResponse>(
      `${appEnvironment.apiBaseUrl}/api/admin/payments/bank-profiles/policies`,
      { profiles }
    );
  }

  getAdminManualPaymentTasks(): Observable<ManualPaymentTaskResponse[]> {
    return this.http.get<ManualPaymentTaskResponse[]>(
      `${appEnvironment.apiBaseUrl}/api/admin/payments/manual-tasks`
    );
  }

  getAdminManualPaymentTaskAccountingTargets(
    managerId: number,
    targetAmountKopecks: number,
    taskId?: number | null
  ): Observable<ManualPaymentTaskAccountingTargetOption[]> {
    let params = new HttpParams()
      .set('managerId', managerId)
      .set('targetAmountKopecks', targetAmountKopecks);
    if (taskId != null) {
      params = params.set('taskId', taskId);
    }
    return this.http.get<ManualPaymentTaskAccountingTargetOption[]>(
      `${appEnvironment.apiBaseUrl}/api/admin/payments/manual-tasks/accounting-targets`,
      { params }
    );
  }

  getAdminManualRecipientMonthlySummary(month: string): Observable<ManualPaymentRecipientMonthlySummaryResponse> {
    const params = month ? new HttpParams().set('month', month) : new HttpParams();
    return this.http.get<ManualPaymentRecipientMonthlySummaryResponse>(
      `${appEnvironment.apiBaseUrl}/api/admin/payments/manual-recipients/monthly-summary`,
      { params }
    );
  }

  createAdminManualPaymentTask(
    request: CreateManualPaymentTaskRequest
  ): Observable<ManualPaymentTaskResponse> {
    return this.http.post<ManualPaymentTaskResponse>(
      `${appEnvironment.apiBaseUrl}/api/admin/payments/manual-tasks`,
      request
    );
  }

  updateAdminManualPaymentTaskStatus(
    taskId: number,
    status: ManualPaymentTaskStatus
  ): Observable<ManualPaymentTaskResponse> {
    return this.http.put<ManualPaymentTaskResponse>(
      `${appEnvironment.apiBaseUrl}/api/admin/payments/manual-tasks/${taskId}/status`,
      { status }
    );
  }

  updateAdminManualPaymentTask(
    taskId: number,
    request: UpdateManualPaymentTaskRequest
  ): Observable<ManualPaymentTaskResponse> {
    return this.http.put<ManualPaymentTaskResponse>(
      `${appEnvironment.apiBaseUrl}/api/admin/payments/manual-tasks/${taskId}`,
      request
    );
  }
}
