import test from 'node:test';
import assert from 'node:assert/strict';
import { loadTsModule } from './load-ts-module.mjs';

const { MemoryScopedQueryCache } = loadTsModule('src/app/core/scoped-query-cache.ts');

const scope = (overrides = {}) => ({
  subject: 'subject-a',
  authEpoch: 3,
  roles: ['WORKER', 'MANAGER'],
  sessionGeneration: 1,
  ...overrides
});

test('mobile cache is memory-scoped by subject, epoch, roles and session', () => {
  const cache = new MemoryScopedQueryCache();
  cache.write(scope(), 'board', 'a', { freshForMs: 100, staleForMs: 200 }, 1_000);
  assert.equal(cache.read(scope(), 'board', 1_050).value, 'a');
  assert.equal(cache.read(scope({ subject: 'subject-b' }), 'board', 1_050), null);
  assert.equal(cache.read(scope(), 'board', 1_050), null);
});

test('mobile cache coalesces revalidation and rejects late delivery after same-scope ABA', async () => {
  const cache = new MemoryScopedQueryCache();
  let resolve;
  let calls = 0;
  const loader = () => {
    calls += 1;
    return new Promise((done) => { resolve = done; });
  };
  const first = cache.swr(scope(), 'profile', loader, { freshForMs: 100, staleForMs: 200 });
  const second = cache.swr(scope(), 'profile', loader, { freshForMs: 100, staleForMs: 200 });
  assert.equal(calls, 1);
  cache.clearForSecurityStatus(401);
  assert.equal(cache.read(scope(), 'profile'), null);
  resolve('late');
  const outcomes = await Promise.allSettled([first.revalidate, second.revalidate]);
  assert.deepEqual(outcomes.map(({ status }) => status), ['rejected', 'rejected']);
  assert.equal(cache.read(scope(), 'profile'), null);
});

test('mobile cache passes an unauthenticated loader through without caching it', async () => {
  const cache = new MemoryScopedQueryCache();
  const context = scope({ subject: null });
  const result = cache.swr(
    context,
    'public',
    async () => 7,
    { freshForMs: 100, staleForMs: 200 }
  );

  assert.equal(await result.revalidate, 7);
  assert.equal(cache.read(context, 'public'), null);
});
