import { HttpClient } from '@angular/common/http';
import { Injectable, signal } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { appEnvironment } from './app-environment';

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
export class ManagerReportReviewAccessApi {
  readonly state = signal<ManagerReportReviewAccessState | null>(null);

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
    if (generation !== this.stateGeneration) {
      return this.refresh(navigationId);
    }
    if (navigationId != null) {
      // A decision is reusable only by guards from this exact Angular
      // navigation. Polling and every later navigation always check the server,
      // so a completed review or a changed authenticated subject cannot inherit
      // stale access state.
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
        `${appEnvironment.apiBaseUrl}/api/manager-report-review/check-in`,
        {}
      )
    );
    if (generation === this.stateGeneration) {
      this.state.set(state);
    }
    return state;
  }

  clear(): void {
    this.stateGeneration += 1;
    this.refreshPromise = null;
    this.navigationDecision = null;
    this.state.set(null);
  }

  private refreshState(): Promise<ManagerReportReviewAccessState> {
    if (this.refreshPromise) {
      return this.refreshPromise;
    }
    const generation = this.stateGeneration;
    const request = firstValueFrom(
      this.http.get<ManagerReportReviewAccessState>(
        `${appEnvironment.apiBaseUrl}/api/manager-report-review/access-state`
      )
    ).then((state) => {
      if (generation === this.stateGeneration) {
        this.state.set(state);
      }
      return state;
    }).finally(() => {
      if (this.refreshPromise === request) {
        this.refreshPromise = null;
      }
    });
    this.refreshPromise = request;
    return request;
  }
}
