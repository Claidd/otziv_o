import { Observable, Subject, of, throwError } from 'rxjs';
import { describe, expect, it, vi } from 'vitest';
import { QueryCacheService } from './query-cache.service';
import type { ScopedAuthContext } from './scoped-query-cache';

const scope: ScopedAuthContext = {
  subject: 'subject-a',
  authEpoch: 4,
  roles: ['MANAGER'],
  sessionGeneration: 1
};
const policy = { freshForMs: 1_000, staleForMs: 5_000 };

describe('QueryCacheService', () => {
  it('coalesces concurrent Observable requests and reuses a fresh snapshot', () => {
    const cache = new QueryCacheService();
    const network = new Subject<number>();
    const loader = vi.fn(() => network.asObservable());
    const firstValues: number[] = [];
    const secondValues: number[] = [];

    cache.query(scope, 'profile', loader, policy).subscribe((value) => firstValues.push(value));
    cache.query(scope, 'profile', loader, policy).subscribe((value) => secondValues.push(value));
    expect(loader).toHaveBeenCalledTimes(1);
    network.next(7);
    network.complete();
    expect(firstValues).toEqual([7]);
    expect(secondValues).toEqual([7]);

    cache.query(scope, 'profile', loader, policy).subscribe((value) => firstValues.push(value));
    expect(loader).toHaveBeenCalledTimes(1);
    expect(firstValues).toEqual([7, 7]);
  });

  it('revalidates stale data before emission and suppresses late delivery after a security clear', () => {
    const cache = new QueryCacheService();
    const now = Date.now();
    cache.write(scope, 'profile', 1, { freshForMs: 0, staleForMs: 10_000 }, now - 1);
    const values: number[] = [];
    cache.query(scope, 'profile', () => of(2), policy).subscribe((value) => values.push(value));
    expect(values).toEqual([2]);

    const late = new Subject<number>();
    const lateValues: number[] = [];
    cache.query(scope, 'team', () => late.asObservable(), policy)
      .subscribe((value) => lateValues.push(value));
    cache.clearForSecurityStatus(403);
    late.next(9);
    late.complete();
    expect(cache.read(scope, 'team')).toBeNull();
    expect(lateValues).toEqual([]);
  });

  it('never falls back to a protected stale snapshot after a security error', () => {
    const cache = new QueryCacheService();
    cache.write(scope, 'team', 7, { freshForMs: 0, staleForMs: 10_000 }, Date.now() - 1);
    const values: number[] = [];
    let receivedStatus: number | null = null;

    cache.query(scope, 'team', () => throwError(() => ({ status: 403 })), policy)
      .subscribe({
        next: (value) => values.push(value),
        error: (error) => { receivedStatus = error.status; }
      });

    expect(values).toEqual([]);
    expect(receivedStatus).toBe(403);
  });

  it('propagates the security error that synchronously resets the cache', () => {
    const cache = new QueryCacheService();
    const denied = { status: 403 };
    let received: unknown = null;
    let completed = false;

    cache.query(scope, 'team', () => new Observable<number>((subscriber) => {
      cache.clearForSecurityStatus(403, denied);
      subscriber.error(denied);
    }), policy).subscribe({
      error: (error) => { received = error; },
      complete: () => { completed = true; }
    });

    expect(received).toBe(denied);
    expect(completed).toBe(false);
    expect(cache.read(scope, 'team')).toBeNull();
  });

  it('does not emit a previously captured fresh snapshot to a late subscriber after clear', () => {
    const cache = new QueryCacheService();
    cache.write(scope, 'profile', 5, policy);
    const protectedResult = cache.query(scope, 'profile', () => of(9), policy);
    const values: number[] = [];

    cache.clear();
    protectedResult.subscribe((value) => values.push(value));

    expect(values).toEqual([]);
  });

  it('does not emit stale fallback after an authentication scope switch', () => {
    const cache = new QueryCacheService();
    cache.write(scope, 'profile', 5, { freshForMs: 0, staleForMs: 10_000 }, Date.now() - 1);
    const network = new Subject<number>();
    const values: number[] = [];
    cache.query(scope, 'profile', () => network.asObservable(), policy)
      .subscribe({ next: (value) => values.push(value), error: () => undefined });

    cache.read({ ...scope, subject: 'subject-b' }, 'profile');
    network.error({ status: 500 });

    expect(values).toEqual([]);
  });

  it('starts a fresh loader after an A-B-A scope transition', () => {
    const cache = new QueryCacheService();
    const oldA = new Subject<number>();
    const values: number[] = [];
    cache.query(scope, 'profile', () => oldA.asObservable(), policy).subscribe();

    cache.read({ ...scope, subject: 'subject-b' }, 'profile');
    cache.read(scope, 'profile');
    const loader = vi.fn(() => of(8));
    cache.query(scope, 'profile', loader, policy).subscribe((value) => values.push(value));

    expect(loader).toHaveBeenCalledTimes(1);
    expect(values).toEqual([8]);
  });

  it('fences an in-flight tagged GET so it cannot undo mutation invalidation', () => {
    const cache = new QueryCacheService();
    const oldRequest = new Subject<number>();
    const values: number[] = [];
    const taggedPolicy = { ...policy, tags: ['team'] };
    cache.query(scope, 'team', () => oldRequest.asObservable(), taggedPolicy)
      .subscribe((value) => values.push(value));

    cache.invalidateTags(['team']);
    oldRequest.next(7);
    oldRequest.complete();

    expect(values).toEqual([]);
    expect(cache.read(scope, 'team')).toBeNull();
    cache.query(scope, 'team', () => of(9), taggedPolicy)
      .subscribe((value) => values.push(value));
    expect(values).toEqual([9]);
  });

  it('unsubscribes the underlying GET when every consumer leaves', () => {
    const cache = new QueryCacheService();
    const cancelled = vi.fn();
    const loader = () => new Observable<number>(() => cancelled);
    const subscription = cache.query(scope, 'board', loader, policy).subscribe();
    subscription.unsubscribe();
    expect(cancelled).toHaveBeenCalledTimes(1);
  });
});
