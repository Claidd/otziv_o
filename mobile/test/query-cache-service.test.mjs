import test from 'node:test';
import assert from 'node:assert/strict';
import { Observable, Subject, of, throwError } from 'rxjs';
import { loadTsModule } from './load-ts-module.mjs';

const { QueryCacheService } = loadTsModule('src/app/core/query-cache.service.ts');

const scope = {
  subject: 'subject-a',
  authEpoch: 4,
  roles: ['MANAGER'],
  sessionGeneration: 1
};
const policy = { freshForMs: 1_000, staleForMs: 5_000 };

test('mobile Observable cache suppresses late delivery after security clear', () => {
  const cache = new QueryCacheService();
  const network = new Subject();
  const values = [];

  cache.query(scope, 'team', () => network.asObservable(), policy)
    .subscribe((value) => values.push(value));
  cache.clearForSecurityStatus(403);
  network.next(9);
  network.complete();

  assert.deepEqual(values, []);
  assert.equal(cache.read(scope, 'team'), null);
});

test('mobile Observable cache blocks security stale fallback and stale ABA fallback', () => {
  const cache = new QueryCacheService();
  cache.write(scope, 'profile', 5, { freshForMs: 0, staleForMs: 10_000 }, Date.now() - 1);
  const securityValues = [];
  let securityStatus = null;
  cache.query(scope, 'profile', () => throwError(() => ({ status: 423 })), policy)
    .subscribe({
      next: (value) => securityValues.push(value),
      error: (error) => { securityStatus = error.status; }
    });
  assert.deepEqual(securityValues, []);
  assert.equal(securityStatus, 423);

  cache.write(scope, 'profile', 6, { freshForMs: 0, staleForMs: 10_000 }, Date.now() - 1);
  const network = new Subject();
  const switchedValues = [];
  cache.query(scope, 'profile', () => network.asObservable(), policy)
    .subscribe({ next: (value) => switchedValues.push(value), error: () => undefined });
  cache.read({ ...scope, subject: 'subject-b' }, 'profile');
  network.error({ status: 500 });
  assert.deepEqual(switchedValues, []);
});

test('mobile Observable cache propagates the security error that resets it synchronously', () => {
  const cache = new QueryCacheService();
  const denied = { status: 423 };
  let received = null;
  let completed = false;

  cache.query(scope, 'profile', () => new Observable((subscriber) => {
    cache.clearForSecurityStatus(423, denied);
    subscriber.error(denied);
  }), policy).subscribe({
    error: (error) => { received = error; },
    complete: () => { completed = true; }
  });

  assert.equal(received, denied);
  assert.equal(completed, false);
  assert.equal(cache.read(scope, 'profile'), null);
});

test('mobile Observable cache does not emit a captured fresh value after clear', () => {
  const cache = new QueryCacheService();
  cache.write(scope, 'profile', 5, policy);
  const result = cache.query(scope, 'profile', () => of(9), policy);
  const values = [];

  cache.clear();
  result.subscribe((value) => values.push(value));

  assert.deepEqual(values, []);
});

test('mobile Observable cache starts a fresh loader after A-B-A scope transition', () => {
  const cache = new QueryCacheService();
  const oldA = new Subject();
  cache.query(scope, 'profile', () => oldA.asObservable(), policy).subscribe();

  cache.read({ ...scope, subject: 'subject-b' }, 'profile');
  cache.read(scope, 'profile');
  let calls = 0;
  const values = [];
  cache.query(scope, 'profile', () => {
    calls += 1;
    return of(8);
  }, policy).subscribe((value) => values.push(value));

  assert.equal(calls, 1);
  assert.deepEqual(values, [8]);
});

test('mobile tag invalidation fences an older GET before it can recache stale data', () => {
  const cache = new QueryCacheService();
  const oldRequest = new Subject();
  const values = [];
  const taggedPolicy = { ...policy, tags: ['team'] };
  cache.query(scope, 'team', () => oldRequest.asObservable(), taggedPolicy)
    .subscribe((value) => values.push(value));

  cache.invalidateTags(['team']);
  oldRequest.next(7);
  oldRequest.complete();

  assert.deepEqual(values, []);
  assert.equal(cache.read(scope, 'team'), null);
  cache.query(scope, 'team', () => of(9), taggedPolicy)
    .subscribe((value) => values.push(value));
  assert.deepEqual(values, [9]);
});
