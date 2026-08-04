export type RumNavigationType = 'navigate' | 'reload' | 'back_forward' | 'prerender' | 'route_change';
export type RumPlatform = 'web' | 'android';
export type RumDurationBucket =
  | 'lt_60_ms'
  | '60_80_ms'
  | '80_150_ms'
  | '150_250_ms'
  | '250_500_ms'
  | '500_1000_ms'
  | '1000_2000_ms'
  | 'gte_2000_ms';

const STATIC_ROUTE_MAP: Readonly<Record<string, string>> = {
  '/': '/',
  '/services': '/services',
  '/prices': '/prices',
  '/payment': '/payment',
  '/refund': '/refund',
  '/offer': '/offer',
  '/privacy': '/privacy',
  '/contacts': '/contacts',
  '/receipt-consent': '/receipt-consent',
  '/pay/success': '/pay/success',
  '/pay/fail': '/pay/fail',
  '/register-client': '/register-client',
  '/register-performer': '/register-performer',
  '/review/c': '/review/c',
  '/cabinet/whatsapp': '/cabinet/whatsapp',
  '/cabinet/manager-control': '/cabinet/manager-control',
  '/admin/manager-control': '/admin/manager-control',
  '/tabs/home': '/',
  '/tabs/companies': '/companies',
  '/tabs/orders': '/orders',
  '/tabs/archive': '/manager/archive',
  '/tabs/common-billing': '/admin/common-billing',
  '/tabs/control': '/admin/manager-control',
  '/tabs/cabinet/manager-control': '/cabinet/manager-control',
  '/tabs/worker': '/worker',
  '/tabs/worker-risk': '/worker/risk',
  '/tabs/leads': '/leads',
  '/tabs/operator': '/operator',
  '/tabs/tbank': '/admin/tbank-payments',
  '/tabs/users': '/admin/users',
  '/tabs/training': '/training',
  '/tabs/whatsapp': '/cabinet/whatsapp'
};

const DYNAMIC_ROUTE_TEMPLATES: ReadonlyArray<[RegExp, string]> = [
  [/^\/pay\/group\/[^/]+$/, '/pay/group/{token}'],
  [/^\/pay\/[^/]+$/, '/pay/{token}'],
  [/^\/review\/editReviews\/[^/]+$/, '/review/editReviews/{orderDetailId}'],
  [/^\/admin\/manager-control\/[^/]+$/, '/admin/manager-control/{managerId}'],
  [/^\/tabs\/home\/[^/]+$/, '/'],
  [/^\/tabs\/orders\/[^/]+\/[^/]+$/, '/orders/{companyId}/{orderId}'],
  [/^\/tabs\/common-billing\/[^/]+$/, '/manager/common-billing'],
  [/^\/tabs\/control\/[^/]+$/, '/admin/manager-control/{managerId}'],
  [/^\/tabs\/review-check\/[^/]+$/, '/review/editReviews/{orderDetailId}'],
  [/^\/tabs\/bots\/[^/]+\/browser$/, '/admin/dictionaries/accounts/{botId}/browser'],
  [/^\/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i, '/review/c']
];

export function sanitizeRouteTemplate(url: string): string | null {
  const path = safePath(url).replace(/\/+$/, '') || '/';
  const staticTemplate = STATIC_ROUTE_MAP[path];
  if (staticTemplate) return staticTemplate;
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

export function sanitizeRumPlatform(value: string | undefined | null): RumPlatform | null {
  return value === 'web' || value === 'android' ? value : null;
}

function safePath(url: string): string {
  try {
    return new URL(url, 'https://rum.invalid').pathname;
  } catch {
    return '/invalid';
  }
}
