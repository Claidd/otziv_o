import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const source = readFileSync(new URL('../src/app/features/manager-control.page.ts', import.meta.url), 'utf8');

test('manager-control background refresh is opt-in and keeps legacy sync as default', () => {
  assert.match(source, /otziv-manager-control-background-refresh/);
  assert.match(source, /if \(this\.backgroundDetailRefreshEnabled\)/);
  assert.match(source, /backgroundDetailRefreshes\.get\(managerId\)/);
  assert.match(source, /existing\.expectedApplyEpoch === this\.detailApplyEpoch/);
  assert.match(source, /const successorApplyEpoch = this\.detailApplyEpoch/);
  assert.match(source, /this\.detailApplyEpoch !== successorApplyEpoch/);
  assert.match(source, /return this\.refreshDetailsInBackground\(managerId\)/);
  assert.match(source, /this\.detailApplyEpoch === entry\.expectedApplyEpoch/);
  assert.match(source, /this\.selectedManagerId\(\) === managerId/);
  assert.doesNotMatch(source, /existing\.expectedApplyEpoch\s*=(?!=)/);
  assert.ok(source.indexOf('if (this.backgroundDetailRefreshEnabled)') < source.indexOf('backgroundDetailRefreshes.get(managerId)'));
});
