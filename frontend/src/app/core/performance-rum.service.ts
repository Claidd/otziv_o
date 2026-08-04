import { Injectable } from '@angular/core';
import { NavigationCancel, NavigationEnd, NavigationError, NavigationStart, Router } from '@angular/router';
import {
  durationBucket,
  sanitizeBuildSha,
  sanitizeNavigationType,
  sanitizeRouteTemplate,
  type ClientPerformanceEvent,
  type RumNavigationType
} from './rum-sanitizer';

const RUM_ENDPOINT = '/api/client-performance';

@Injectable({ providedIn: 'root' })
export class PerformanceRumService {
  private readonly sampled = sampledSession();
  private readonly buildSha = sanitizeBuildSha(
    document.querySelector<HTMLMetaElement>('meta[name="otziv-build-sha"]')?.content
  );
  private readonly navigationStarts = new Map<number, number>();
  private recordedInitialNavigation = false;

  constructor(private readonly router: Router) {
    if (!this.sampled) return;
    this.router.events.subscribe((event) => {
      if (event instanceof NavigationStart) {
        this.navigationStarts.set(event.id, performance.now());
        return;
      }
      if (event instanceof NavigationCancel || event instanceof NavigationError) {
        this.navigationStarts.delete(event.id);
        return;
      }
      if (!(event instanceof NavigationEnd)) return;

      const startedAt = this.navigationStarts.get(event.id);
      this.navigationStarts.delete(event.id);
      const initial = !this.recordedInitialNavigation;
      this.recordedInitialNavigation = true;
      const routeTemplate = sanitizeRouteTemplate(event.urlAfterRedirects);
      if (routeTemplate === null || startedAt == null) return;
      const navigationType: RumNavigationType = initial ? initialNavigationType() : 'route_change';
      const durationMs = initial ? performance.now() : performance.now() - startedAt;
      this.send({
        routeTemplate,
        navigationType,
        durationBucket: durationBucket(durationMs),
        buildSha: this.buildSha,
        platform: 'web'
      });
    });
  }

  private send(event: ClientPerformanceEvent): void {
    const body = JSON.stringify(event);
    void fetch(RUM_ENDPOINT, {
      method: 'POST',
      body,
      headers: { 'Content-Type': 'application/json' },
      credentials: 'omit',
      referrerPolicy: 'no-referrer',
      keepalive: true
    }).catch(() => undefined);
  }
}

function sampledSession(): boolean {
  const raw = document.querySelector<HTMLMetaElement>('meta[name="otziv-rum-sample-rate"]')?.content;
  const rate = Math.min(0.1, Math.max(0, Number(raw ?? 0) || 0));
  return rate > 0 && Math.random() < rate;
}

function initialNavigationType(): Exclude<RumNavigationType, 'route_change'> {
  const entry = performance.getEntriesByType('navigation')[0] as PerformanceNavigationTiming | undefined;
  return sanitizeNavigationType(entry?.type);
}
