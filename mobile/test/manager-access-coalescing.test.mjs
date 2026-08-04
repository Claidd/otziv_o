import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const service = readFileSync(new URL('../src/app/core/manager-report-review-access.service.ts', import.meta.url), 'utf8');
const guard = readFileSync(new URL('../src/app/core/role.guard.ts', import.meta.url), 'utf8');

test('manager access coalesces in-flight checks and scopes every decision to a navigation id', () => {
  assert.match(service, /private refreshPromise:/);
  assert.match(service, /navigationDecision\?\.id === navigationId/);
  assert.doesNotMatch(service, /if \(denied\?\.restricted\) return denied/);
  assert.match(guard, /refresh\(router\.getCurrentNavigation\(\)\?\.id\)/);
});
