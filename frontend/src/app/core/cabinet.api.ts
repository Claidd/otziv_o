import { HttpClient, HttpContext, HttpParams } from '@angular/common/http';
import { Injectable } from '@angular/core';
import { Observable } from 'rxjs';
import { appEnvironment } from './app-environment';
import { SKIP_AUTH_REDIRECT_ON_401 } from './auth-http-context';
import { AuthService } from './auth.service';
import { DailyWorkProgress } from './daily-progress';
import { QueryCacheService } from './query-cache.service';
import type {
  CreateManualPaymentTaskRequest,
  ManualPaymentTaskResponse,
  ManualPaymentType,
  ManualPaymentTaskStatus,
  UpdateManualPaymentTaskRequest
} from './payments.api';

export type {
  CreateManualPaymentTaskRequest,
  ManualPaymentTaskResponse,
  ManualPaymentType,
  ManualPaymentTaskStatus,
  UpdateManualPaymentTaskRequest
} from './payments.api';

export interface UserLk {
  username: string;
  role: string;
  image: number;
  leadCount: number;
  reviewCount: number;
}

export interface UserStat {
  id: number;
  fio: string;
  imageId: number;
  coefficient?: number | null;
  percentNoPay?: number | null;
  avgPublish1Day?: number | null;
  zpPayMap?: string | null;
  zpPayMapMonth?: string | null;
  sum1Day: number;
  sum1Week: number;
  sum1Month: number;
  sum1Year: number;
  sumOrders1Month: number;
  sumOrders2Month: number;
  percent1Day: number;
  percent1Week: number;
  percent1Month: number;
  percent1Year: number;
  percent1MonthOrders: number;
  percent2MonthOrders: number;
}

export interface StatDto {
  zpPayMap?: string | null;
  zpPayMapMonth?: string | null;
  orderPayMap?: string | null;
  orderPayMapMonth?: string | null;
  sum1DayPay: number;
  sum1WeekPay: number;
  sum1MonthPay: number;
  sum1YearPay: number;
  sumOrders1MonthPay: number;
  sumOrders2MonthPay: number;
  newLeads: number;
  leadsInWork: number;
  percent1DayPay: number;
  percent1WeekPay: number;
  percent1MonthPay: number;
  percent1YearPay: number;
  percent1MonthOrdersPay: number;
  percent2MonthOrdersPay: number;
  percent1NewLeadsPay: number;
  percent2InWorkLeadsPay: number;
  sum1Day: number;
  sum1Week: number;
  sum1Month: number;
  sum1Year: number;
  sumOrders1Month: number;
  sumOrders2Month: number;
  percent1Day: number;
  percent1Week: number;
  percent1Month: number;
  percent1Year: number;
  percent1MonthOrders: number;
  percent2MonthOrders: number;
}

export interface CabinetProfile {
  date: string;
  user: UserLk;
  workerZp: UserStat;
  managerPerformance?: ManagerPerformanceScore | null;
  dailyProgress?: DailyWorkProgress | null;
  teamDailyProgress?: DailyWorkProgress | null;
}

export interface ManagerManualPaymentSettings {
  profileId?: number | null;
  profileName: string;
  paymentPolicy: string;
  manualPaymentEnabled: boolean;
  manualPaymentType?: ManualPaymentType | string | null;
  manualPhone: string;
  manualRecipientName: string;
  manualPaymentUrl?: string | null;
  manualPaymentButtonLabel?: string | null;
}

export interface UpdateManagerManualPaymentSettingsRequest {
  manualPaymentType?: ManualPaymentType | string | null;
  manualPhone: string;
  manualRecipientName: string;
  manualPaymentUrl?: string | null;
  manualPaymentButtonLabel?: string | null;
}

export interface WhatsAppClientStatus {
  clientId: string;
  configured: boolean;
  ready: boolean;
  authenticated: boolean;
  state: string;
  lastQrAt?: string | null;
  lastReadyAt?: string | null;
  lastError?: string | null;
  hasQr: boolean;
  qrDataUrl?: string | null;
  message?: string | null;
}

export interface CabinetUserInfo {
  date: string;
  currentUser: UserLk;
  workerZp: UserStat;
}

export interface TeamMember {
  id: number;
  userId: number;
  login: string;
  fio: string;
  imageId: number;
  sum1Month?: number;
  order1Month?: number;
  review1Month?: number;
  payment1Month?: number;
  leadsInWorkInMonth?: number;
  leadsNew?: number;
  leadsInWork?: number;
  percentInWork?: number;
  newOrder?: number;
  inCorrect?: number;
  intVigul?: number;
  publish?: number;
  averageDailyActiveWorkSeconds?: number;
  dailyProgress?: DailyWorkProgress | null;
  monthlyProgress?: DailyWorkProgress | null;
  dailyNetworkViolations?: WorkerNetworkViolationStats | null;
  monthlyNetworkViolations?: WorkerNetworkViolationStats | null;
  acceptsCompanyTransfers?: boolean | null;
}

export interface WorkerNetworkViolationStats {
  visible: boolean;
  episodeCount: number;
  attemptCount: number;
  daysWithViolations: number;
  severity: 'NONE' | 'WARNING' | 'CRITICAL';
  details: WorkerNetworkViolationDetail[];
}

export interface WorkerNetworkViolationDetail {
  firstSeenAt: string;
  lastSeenAt: string;
  reason: string;
  scope: string;
  attemptCount: number;
  provider?: string | null;
  clientEvidence?: string | null;
  blocked: boolean;
}

export interface TeamResponse {
  date: string;
  role: string;
  canEditUsers: boolean;
  canAddUsers: boolean;
  canOpenUserInfo: boolean;
  managers: TeamMember[];
  marketologs: TeamMember[];
  workers: TeamMember[];
  operators: TeamMember[];
  patterns?: TeamPatternAnalysis | null;
}

export type TeamPatternConfidence = 'INSUFFICIENT' | 'LIMITED' | 'MODERATE';
export type TeamPatternTone = 'NEUTRAL' | 'INFO' | 'WARNING' | 'POSITIVE';

export interface TeamPatternInsight {
  code: string;
  tone: TeamPatternTone;
  confidence: TeamPatternConfidence;
  title: string;
  message: string;
}

export interface WorkerPatternAnalysis {
  userId: number;
  publicationCount: number;
  blockedAccountCount: number;
  recoveryCount: number;
  networkEpisodeCount: number;
  blockRate: number;
  recoveryRate: number;
  networkRate: number;
  teamMedianBlockRate: number;
  teamMedianRecoveryRate: number;
  teamMedianNetworkRate: number;
  confidence: TeamPatternConfidence;
  insights: TeamPatternInsight[];
}

export interface TeamPatternAnalysis {
  visible: boolean;
  from: string;
  to: string;
  confidence: TeamPatternConfidence;
  workerCount: number;
  publicationCount: number;
  insights: TeamPatternInsight[];
  workers: Record<string, WorkerPatternAnalysis>;
}

export interface ScoreUser {
  fio: string;
  role: string;
  salary?: number | null;
  totalSum?: number | null;
  zpTotal?: number | null;
  newCompanies?: number | null;
  newOrders?: number | null;
  correctOrders?: number | null;
  inVigul?: number | null;
  inPublish?: number | null;
  imageId?: number | null;
  userId?: number | null;
  order1Month?: number | null;
  review1Month?: number | null;
  leadsNew?: number | null;
  leadsInWork?: number | null;
  percentInWork?: number | null;
  managerPerformance?: ManagerPerformanceScore | null;
}

export interface ManagerPerformanceScore {
  managerId: number;
  managerUserId?: number | null;
  performanceScore: number;
  loadAdjustedPerformanceScore: number;
  grade: string;
  workloadIndex: number;
  workloadLevel: 'LOW' | 'NORMAL' | 'HIGH' | 'EXTREME' | string;
  workloadTotal: number;
  workloadOrder: number;
  workloadWorker: number;
  actionTotal: number;
  incomingProblemCount: number;
  backlogCount: number;
  avgDailyWorkload: number;
  avgDailyOverdue: number;
  openCount: number;
  handledCount: number;
  problemSlaRate: number;
  clientSlaRate: number;
  overdueRate: number;
  averageOverdueAgeDays: number;
  clientReplyMedianMinutes: number;
  clientReplyP90Minutes: number;
  riskResolutionAvgHours: number;
  reopenRate: number;
  controlAcceptedCount: number;
  controlClosedCount: number;
  fastClickCount: number;
  problemSpeedScore: number;
  clientResponseScore: number;
  overdueControlScore: number;
  specialistRiskScore: number;
  riskQualityScore: number;
  controlDisciplineScore: number;
  stabilityScore: number;
  teamProgressEligibleDays: number;
  teamProgressReached100Days: number;
  teamProgressIncompleteDays: number;
  teamProgressReached100Rate: number;
  teamProgressAveragePercent: number;
  teamProgressMissedWorkerDays: number;
  teamCompletionScore: number;
}

export interface ScoreResponse {
  date: string;
  user: UserLk;
  financeVisible: boolean;
  managerPerformanceVisible?: boolean;
  groups: {
    managers: ScoreUser[];
    marketologs: ScoreUser[];
    workers: ScoreUser[];
    operators: ScoreUser[];
  };
}

export interface AnalyticsResponse {
  date: string;
  period?: AnalyticsPeriod;
  user: UserLk;
  stats: StatDto;
}

export type CacheOptions = {
  forceRefresh?: boolean;
  skipAuthRedirectOn401?: boolean;
};

export type AnalyticsPeriod = {
  from: string;
  to: string;
  allTime: boolean;
};

export type AnalyticsOptions = CacheOptions & {
  from?: string;
  to?: string;
  allTime?: boolean;
};

export type TeamOptions = CacheOptions & {
  month?: string;
};

@Injectable({ providedIn: 'root' })
export class CabinetApi {
  private readonly cabinetCachePolicy = {
    freshForMs: 60_000,
    staleForMs: 5 * 60_000
  } as const;

  constructor(
    private readonly http: HttpClient,
    private readonly auth: AuthService,
    private readonly queryCache: QueryCacheService
  ) {}

  getProfile(date?: string, options: CacheOptions = {}): Observable<CabinetProfile> {
    return this.queryCache.query(
      this.auth.cacheScope(),
      this.queryKey('profile', date ?? 'current'),
      () =>
      this.http.get<CabinetProfile>(`${appEnvironment.apiBaseUrl}/api/cabinet/profile`, {
        context: this.requestContext(options),
        params: this.paramsWithDate(date, options)
      }),
      { ...this.cabinetCachePolicy, tags: ['cabinet-profile'] },
      options.forceRefresh
    );
  }

  getUserInfo(userId: number, date?: string, options: CacheOptions = {}): Observable<CabinetUserInfo> {
    return this.queryCache.query(
      this.auth.cacheScope(),
      this.queryKey('user-info', String(userId), date ?? 'current'),
      () =>
      this.http.get<CabinetUserInfo>(`${appEnvironment.apiBaseUrl}/api/cabinet/user-info`, {
        params: this.paramsWithDate(date, options).set('userId', userId)
      }),
      { ...this.cabinetCachePolicy, tags: ['cabinet-user-info'] },
      options.forceRefresh
    );
  }

  getTeam(date?: string, options: TeamOptions = {}): Observable<TeamResponse> {
    return this.queryCache.query(
      this.auth.cacheScope(),
      this.queryKey('team', date ?? 'current', options.month ?? 'current-month'),
      () =>
      this.http.get<TeamResponse>(`${appEnvironment.apiBaseUrl}/api/cabinet/team`, {
        params: options.month
          ? this.paramsWithDate(date, options).set('month', options.month)
          : this.paramsWithDate(date, options)
      }),
      { ...this.cabinetCachePolicy, tags: ['cabinet-team'] },
      options.forceRefresh
    );
  }

  clearTeamCache(): void {
    this.queryCache.invalidateTags(['cabinet-team']);
  }

  getScore(date?: string, options: CacheOptions = {}): Observable<ScoreResponse> {
    return this.queryCache.query(
      this.auth.cacheScope(),
      this.queryKey('score', date ?? 'current'),
      () =>
      this.http.get<ScoreResponse>(`${appEnvironment.apiBaseUrl}/api/cabinet/score`, {
        params: this.paramsWithDate(date, options)
      }),
      { ...this.cabinetCachePolicy, tags: ['cabinet-score'] },
      options.forceRefresh
    );
  }

  getAnalytics(date?: string, options: AnalyticsOptions = {}): Observable<AnalyticsResponse> {
    return this.queryCache.query(
      this.auth.cacheScope(),
      this.queryKey(
        'analytics',
        date ?? 'current',
        options.allTime ? 'all-time' : 'bounded',
        options.from ?? 'auto-from',
        options.to ?? 'auto-to'
      ),
      () =>
      this.http.get<AnalyticsResponse>(`${appEnvironment.apiBaseUrl}/api/cabinet/analyse`, {
        params: this.paramsWithAnalyticsPeriod(date, options)
      }),
      { ...this.cabinetCachePolicy, tags: ['cabinet-analytics'] },
      options.forceRefresh
    );
  }

  getWhatsAppBindingStatus(options: CacheOptions = {}): Observable<WhatsAppClientStatus> {
    return this.http.get<WhatsAppClientStatus>(`${appEnvironment.apiBaseUrl}/api/cabinet/whatsapp`, {
      context: this.requestContext(options)
    });
  }

  getManagerManualPaymentSettings(options: CacheOptions = {}): Observable<ManagerManualPaymentSettings> {
    return this.http.get<ManagerManualPaymentSettings>(
      `${appEnvironment.apiBaseUrl}/api/cabinet/payment-profile/manual`,
      { context: this.requestContext(options) }
    );
  }

  updateManagerManualPaymentSettings(
    request: UpdateManagerManualPaymentSettingsRequest
  ): Observable<ManagerManualPaymentSettings> {
    return this.http.put<ManagerManualPaymentSettings>(
      `${appEnvironment.apiBaseUrl}/api/cabinet/payment-profile/manual`,
      request
    );
  }

  getManagerManualPaymentTasks(options: CacheOptions = {}): Observable<ManualPaymentTaskResponse[]> {
    return this.http.get<ManualPaymentTaskResponse[]>(
      `${appEnvironment.apiBaseUrl}/api/cabinet/manual-payment-tasks`,
      { context: this.requestContext(options) }
    );
  }

  createManagerManualPaymentTask(
    request: CreateManualPaymentTaskRequest
  ): Observable<ManualPaymentTaskResponse> {
    return this.http.post<ManualPaymentTaskResponse>(
      `${appEnvironment.apiBaseUrl}/api/cabinet/manual-payment-tasks`,
      request
    );
  }

  updateManagerManualPaymentTaskStatus(
    taskId: number,
    status: ManualPaymentTaskStatus
  ): Observable<ManualPaymentTaskResponse> {
    return this.http.put<ManualPaymentTaskResponse>(
      `${appEnvironment.apiBaseUrl}/api/cabinet/manual-payment-tasks/${taskId}/status`,
      { status }
    );
  }

  updateManagerManualPaymentTask(
    taskId: number,
    request: UpdateManualPaymentTaskRequest
  ): Observable<ManualPaymentTaskResponse> {
    return this.http.put<ManualPaymentTaskResponse>(
      `${appEnvironment.apiBaseUrl}/api/cabinet/manual-payment-tasks/${taskId}`,
      request
    );
  }

  imageUrl(imageId?: number | null): string {
    const id = imageId || 1;
    return `${appEnvironment.backendBaseUrl}/images/${id}`;
  }

  private paramsWithDate(date?: string, options: CacheOptions = {}): HttpParams {
    let params = date ? new HttpParams().set('date', date) : new HttpParams();

    if (options.forceRefresh) {
      params = params.set('refresh', 'true');
    }

    return params;
  }

  private paramsWithAnalyticsPeriod(date?: string, options: AnalyticsOptions = {}): HttpParams {
    let params = this.paramsWithDate(date, options);

    if (options.allTime) {
      params = params.set('allTime', 'true');
    } else {
      if (options.from) {
        params = params.set('from', options.from);
      }
      if (options.to) {
        params = params.set('to', options.to);
      }
    }

    return params;
  }

  private requestContext(options: CacheOptions): HttpContext | undefined {
    if (!options.skipAuthRedirectOn401) {
      return undefined;
    }

    return new HttpContext().set(SKIP_AUTH_REDIRECT_ON_401, true);
  }

  private queryKey(scope: string, ...parts: string[]): string {
    return [scope, ...parts].join(':');
  }
}
