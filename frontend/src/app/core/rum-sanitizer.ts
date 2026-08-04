export type RumNavigationType = 'navigate' | 'reload' | 'back_forward' | 'prerender' | 'route_change';
export type RumDurationBucket =
  | 'lt_60_ms'
  | '60_80_ms'
  | '80_150_ms'
  | '150_250_ms'
  | '250_500_ms'
  | '500_1000_ms'
  | '1000_2000_ms'
  | 'gte_2000_ms';

export interface ClientPerformanceEvent {
  routeTemplate: string;
  navigationType: RumNavigationType;
  durationBucket: RumDurationBucket;
  buildSha: string;
  platform: 'web' | 'android';
}

const STATIC_ROUTE_TEMPLATES = new Set([
  '/', '/services', '/prices', '/payment', '/refund', '/offer', '/privacy', '/contacts',
  '/receipt-consent', '/pay/success', '/pay/fail', '/register-client', '/register-performer',
  '/auth/restart', '/leads', '/operator', '/companies', '/orders', '/manager', '/manager/archive',
  '/manager/common-billing', '/worker/risk', '/manager/worker-risk', '/worker', '/performer',
  '/training', '/admin/team', '/admin/score', '/cabinet/whatsapp', '/cabinet/manager-control',
  '/admin/analyse', '/admin/archive', '/admin/manager-control', '/admin/notification-media',
  '/admin/performers', '/manager/control', '/admin/tbank-payments', '/admin/common-billing',
  '/admin/reputation-ai', '/review/c', '/admin/cities', '/admin/dictionaries/phones',
  '/admin/dictionaries', '/admin/mobile-update', '/admin/workload-monitor', '/admin/users',
  '/admin/users/new', '/not-found'
]);

const DYNAMIC_ROUTE_TEMPLATES: ReadonlyArray<[RegExp, string]> = [
  [/^\/pay\/group\/[^/]+$/, '/pay/group/{token}'],
  [/^\/pay\/[^/]+$/, '/pay/{token}'],
  [/^\/orders\/[^/]+\/[^/]+$/, '/orders/{companyId}/{orderId}'],
  [/^\/manager\/orders\/[^/]+\/[^/]+$/, '/manager/orders/{companyId}/{orderId}'],
  [/^\/admin\/manager-control\/[^/]+$/, '/admin/manager-control/{managerId}'],
  [/^\/admin\/user-info\/[^/]+$/, '/admin/user-info/{userId}'],
  [/^\/review\/editReviews\/[^/]+$/, '/review/editReviews/{orderDetailId}'],
  [/^\/admin\/dictionaries\/accounts\/[^/]+\/browser$/, '/admin/dictionaries/accounts/{botId}/browser'],
  [/^\/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i, '/review/c']
];

export function sanitizeRouteTemplate(url: string): string | null {
  const path = safePath(url).replace(/\/+$/, '') || '/';
  if (STATIC_ROUTE_TEMPLATES.has(path)) return path;
  return DYNAMIC_ROUTE_TEMPLATES.find(([pattern]) => pattern.test(path))?.[1] ?? null;
}

export function durationBucket(value: number): RumDurationBucket {
  const duration = Number.isFinite(value) && value >= 0 ? value : 0;
  if (duration < 60) return 'lt_60_ms';
  if (duration < 80) return '60_80_ms';
  if (duration < 150) return '80_150_ms';
  if (duration < 250) return '150_250_ms';
  if (duration < 500) return '250_500_ms';
  if (duration < 1_000) return '500_1000_ms';
  if (duration < 2_000) return '1000_2000_ms';
  return 'gte_2000_ms';
}

export function sanitizeNavigationType(value: string | undefined): Exclude<RumNavigationType, 'route_change'> {
  return value === 'reload' || value === 'back_forward' || value === 'prerender' ? value : 'navigate';
}

export function sanitizeBuildSha(value: string | undefined): string {
  const normalized = value?.trim().toLowerCase();
  return normalized && /^[0-9a-f]{7,40}$/.test(normalized) ? normalized : 'unknown';
}

function safePath(url: string): string {
  try {
    return new URL(url, 'https://rum.invalid').pathname;
  } catch {
    return '/invalid';
  }
}
