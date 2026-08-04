import { describe, expect, it } from 'vitest';
import {
  durationBucket,
  sanitizeBuildSha,
  sanitizeNavigationType,
  sanitizeRouteTemplate
} from './rum-sanitizer';

describe('RUM sanitizer', () => {
  it('maps routes to the backend allowlist without query values or ids', () => {
    expect(sanitizeRouteTemplate('/admin/manager-control/817?email=user@example.test'))
      .toBe('/admin/manager-control/{managerId}');
    expect(sanitizeRouteTemplate('/pay/top-secret-token?phone=79000000000')).toBe('/pay/{token}');
    expect(sanitizeRouteTemplate('/unknown/user@example.test/817')).toBeNull();
  });

  it('emits only backend-supported coarse dimensions', () => {
    expect(durationBucket(59.9)).toBe('lt_60_ms');
    expect(durationBucket(60)).toBe('60_80_ms');
    expect(durationBucket(800)).toBe('500_1000_ms');
    expect(sanitizeNavigationType('back_forward')).toBe('back_forward');
    expect(sanitizeNavigationType('invalid')).toBe('navigate');
    expect(sanitizeBuildSha('ABCDEF123')).toBe('abcdef123');
    expect(sanitizeBuildSha('release-user@example.test')).toBe('unknown');
  });
});
