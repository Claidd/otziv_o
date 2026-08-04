import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const mobile = readFileSync(new URL('../src/app/features/worker.page.ts', import.meta.url), 'utf8');
const web = readFileSync(
  new URL('../../frontend/src/app/features/worker/worker-board.component.ts', import.meta.url),
  'utf8'
);
const mobileApi = readFileSync(new URL('../src/app/core/api.service.ts', import.meta.url), 'utf8');
const webApi = readFileSync(new URL('../../frontend/src/app/core/worker.api.ts', import.meta.url), 'utf8');

for (const [client, source] of [['mobile', mobile], ['web', web]]) {
  test(`${client} worker progress polling pauses without a background wake loop`, () => {
    assert.match(source, /@HostListener\('document:visibilitychange'\)/);
    assert.match(source, /@HostListener\('window:online'\)/);
    assert.match(source, /@HostListener\('window:offline'\)/);
    assert.match(source, /document\.visibilityState !== 'visible' \|\| !navigator\.onLine[\s\S]{0,220}return;/);
    assert.doesNotMatch(
      source,
      /if \(document\.visibilityState !== 'visible' \|\| !navigator\.onLine\) \{\s*this\.scheduleProgressRefresh\(true\)/
    );
  });

  test(`${client} persists a read-only flow redirect through a coalesced command`, () => {
    assert.match(source, /board\.flowSyncRequired !== true \|\| this\.flowSyncPromise !== null/);
    assert.match(source, /this\.flowSyncPromise = pending/);
    assert.match(source, /\.catch\(\(\) => undefined\)/);
  });
}

test('worker clients expose the explicit flow synchronization command', () => {
  assert.match(webApi, /post<void>\(`\$\{appEnvironment\.apiBaseUrl\}\/api\/worker\/flow-state\/sync`, \{\}\)/);
  assert.match(mobileApi, /post<void>\(this\.apiUrl\('\/api\/worker\/flow-state\/sync'\), \{\}\)/);
});

test('cached mobile worker view resumes progress polling on Ionic re-entry', () => {
  assert.match(
    mobile,
    /ionViewWillEnter\(\): void \{[\s\S]*?if \(shouldReload && !loadedFromIntent\) \{[\s\S]*?return;[\s\S]*?if \(!loadedFromIntent\) \{[\s\S]*?scheduleProgressRefresh\(this\.board\(\)\?\.dailyProgress\?\.updating === true\)/
  );
  assert.match(mobile, /ionViewDidLeave\(\): void \{[\s\S]*?clearProgressRefreshTimer\(\)/);
});
