import test from 'node:test';
import assert from 'node:assert/strict';
import { loadTsModule } from './load-ts-module.mjs';

const { VisibilityAwarePoller } = loadTsModule('src/app/core/visibility-aware-poller.ts');

function fakeScheduler() {
  const callbacks = [];
  return {
    callbacks,
    scheduler: {
      set(_delay, callback) {
        callbacks.push(callback);
        return callback;
      },
      clear(handle) {
        const index = callbacks.indexOf(handle);
        if (index >= 0) callbacks.splice(index, 1);
      }
    },
    async runNext() {
      const callback = callbacks.shift();
      assert.ok(callback);
      callback();
      await Promise.resolve();
      await Promise.resolve();
    }
  };
}

test('poller pauses while unavailable and never overlaps work', async () => {
  const fake = fakeScheduler();
  let available = false;
  let calls = 0;
  let finish;
  const poller = new VisibilityAwarePoller(
    () => {
      calls += 1;
      return new Promise((resolve) => { finish = resolve; });
    },
    60_000,
    () => available,
    fake.scheduler
  );
  poller.start(true);
  await fake.runNext();
  assert.equal(calls, 0);

  available = true;
  poller.availabilityChanged();
  await fake.runNext();
  assert.equal(calls, 1);
  poller.availabilityChanged();
  assert.equal(fake.callbacks.length, 0);
  finish();
  await Promise.resolve();
  await Promise.resolve();
  assert.equal(fake.callbacks.length, 1);
  poller.stop();
  assert.equal(fake.callbacks.length, 0);
});
