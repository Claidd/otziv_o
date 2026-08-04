import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { ManagerReportReviewAccessApi, type ManagerReportReviewAccessState } from './manager-report-review-access.api';

const state = (restricted: boolean): ManagerReportReviewAccessState => ({
  pending: restricted,
  restricted,
  questionCount: restricted ? 1 : 0,
  answeredQuestionCount: 0
});

describe('ManagerReportReviewAccessApi', () => {
  let api: ManagerReportReviewAccessApi;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    api = TestBed.inject(ManagerReportReviewAccessApi);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('coalesces an in-flight access check and reuses allow only in the same navigation', async () => {
    const first = api.refresh(10);
    const concurrent = api.refresh(10);
    const request = http.expectOne((candidate) => candidate.url.endsWith('/api/manager-report-review/access-state'));
    request.flush(state(false));

    await expect(first).resolves.toMatchObject({ restricted: false });
    await expect(concurrent).resolves.toMatchObject({ restricted: false });
    await expect(api.refresh(10)).resolves.toMatchObject({ restricted: false });
    http.expectNone((candidate) => candidate.url.endsWith('/api/manager-report-review/access-state'));

    const nextNavigation = api.refresh(11);
    http.expectOne((candidate) => candidate.url.endsWith('/api/manager-report-review/access-state'))
      .flush(state(false));
    await nextNavigation;
  });

  it('reuses deny only in the same navigation and observes later review completion', async () => {
    const denied = api.refresh(20);
    http.expectOne((candidate) => candidate.url.endsWith('/api/manager-report-review/access-state'))
      .flush(state(true));
    await denied;

    const nextNavigation = api.refresh(21);
    http.expectOne((candidate) => candidate.url.endsWith('/api/manager-report-review/access-state'))
      .flush(state(true));
    await expect(nextNavigation).resolves.toMatchObject({ restricted: true });
    await expect(api.refresh(21)).resolves.toMatchObject({ restricted: true });
    http.expectNone((candidate) => candidate.url.endsWith('/api/manager-report-review/access-state'));

    const refreshed = api.refresh(22);
    http.expectOne((candidate) => candidate.url.endsWith('/api/manager-report-review/access-state'))
      .flush(state(false));
    await expect(refreshed).resolves.toMatchObject({ restricted: false });
  });
});
