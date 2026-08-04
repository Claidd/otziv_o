import { HttpClient } from '@angular/common/http';
import { Injectable, signal } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { mobileEnvironment } from './mobile-environment';

export interface ManagerReportReviewAccessState {
  pending: boolean;
  restricted: boolean;
  reviewId?: number | null;
  summaryDate?: string | null;
  restrictedFrom?: string | null;
  reviewStatus?: string | null;
  questionCount: number;
  answeredQuestionCount: number;
  readingStartedAt?: string | null;
  readingConfirmedAt?: string | null;
  message?: string | null;
}

@Injectable({ providedIn: 'root' })
export class ManagerReportReviewAccessService {
  readonly state = signal<ManagerReportReviewAccessState | null>(null);

  private notifiedReviewId: number | null = null;
  private refreshPromise: Promise<ManagerReportReviewAccessState> | null = null;
  private navigationDecision: { id: number; state: ManagerReportReviewAccessState } | null = null;
  private stateGeneration = 0;

  constructor(private readonly http: HttpClient) {}

  async refresh(navigationId?: number | null): Promise<ManagerReportReviewAccessState> {
    if (navigationId != null && this.navigationDecision?.id === navigationId) {
      return this.navigationDecision.state;
    }
    const generation = this.stateGeneration;
    const state = await this.refreshState();
    if (generation !== this.stateGeneration) return this.refresh(navigationId);
    if (navigationId != null) {
      // Scope both allow and deny decisions to one Angular navigation. Calls
      // from the visibility-aware poller have no navigation id and therefore
      // always observe review completion and account/session changes.
      this.navigationDecision = { id: navigationId, state };
    }
    return state;
  }

  async checkIn(): Promise<ManagerReportReviewAccessState> {
    const generation = ++this.stateGeneration;
    this.refreshPromise = null;
    this.navigationDecision = null;
    const state = await firstValueFrom(
      this.http.post<ManagerReportReviewAccessState>(
        this.apiUrl('/api/manager-report-review/check-in'),
        {}
      )
    );
    if (generation === this.stateGeneration) this.state.set(state);
    return state;
  }

  shouldNotify(state: ManagerReportReviewAccessState): boolean {
    if (!state.pending) {
      return false;
    }
    const reviewId = state.reviewId ?? -1;
    if (this.notifiedReviewId === reviewId) {
      return false;
    }
    this.notifiedReviewId = reviewId;
    return true;
  }

  clear(): void {
    this.stateGeneration += 1;
    this.refreshPromise = null;
    this.navigationDecision = null;
    this.state.set(null);
    this.notifiedReviewId = null;
  }

  private apiUrl(path: string): string {
    return `${mobileEnvironment.apiBaseUrl}${path}`;
  }

  private refreshState(): Promise<ManagerReportReviewAccessState> {
    if (this.refreshPromise) return this.refreshPromise;
    const generation = this.stateGeneration;
    const request = firstValueFrom(
      this.http.get<ManagerReportReviewAccessState>(
        this.apiUrl('/api/manager-report-review/access-state')
      )
    ).then((state) => {
      if (generation === this.stateGeneration) {
        this.state.set(state);
      }
      return state;
    }).finally(() => {
      if (this.refreshPromise === request) this.refreshPromise = null;
    });
    this.refreshPromise = request;
    return request;
  }
}

export function isManagerReportReviewPersonalRoute(url: string): boolean {
  const path = (url || '').split('?')[0].replace(/\/+$/, '');
  return path === '/tabs/home'
    || path === '/tabs/home/profile'
    || path === '/tabs/profile';
}
