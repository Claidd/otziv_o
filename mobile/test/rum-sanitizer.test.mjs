import test from 'node:test';
import assert from 'node:assert/strict';
import { loadTsModule } from './load-ts-module.mjs';

const {
  durationBucket,
  sanitizeBuildSha,
  sanitizeNavigationType,
  sanitizeRumPlatform,
  sanitizeRouteTemplate
} = loadTsModule('src/app/core/rum-sanitizer.ts');

test('mobile RUM maps only to backend-supported templates and coarse dimensions', () => {
  assert.equal(
    sanitizeRouteTemplate('/tabs/orders/123/998?phone=79000000000'),
    '/orders/{companyId}/{orderId}'
  );
  assert.equal(
    sanitizeRouteTemplate('/tabs/control/998?token=secret'),
    '/admin/manager-control/{managerId}'
  );
  assert.equal(sanitizeRouteTemplate('/unknown/user@example.test'), null);
  assert.equal(durationBucket(70), '60_80_ms');
  assert.equal(durationBucket(2_100), 'gte_2000_ms');
  assert.equal(sanitizeNavigationType('invalid'), 'navigate');
  assert.equal(sanitizeBuildSha('1234567ABC'), '1234567abc');
  assert.equal(sanitizeBuildSha('user@example.test'), 'unknown');
  assert.equal(sanitizeRumPlatform('android'), 'android');
  assert.equal(sanitizeRumPlatform('web'), 'web');
  assert.equal(sanitizeRumPlatform('ios'), null);
});
