import { describe, expect, it, vi } from 'vitest';
import { MemoryScopedQueryCache, type ScopedAuthContext } from './scoped-query-cache';

const scope = (overrides: Partial<ScopedAuthContext> = {}): ScopedAuthContext => ({
  subject: 'subject-a',
  authEpoch: 7,
  roles: ['WORKER', 'MANAGER'],
  sessionGeneration: 1,
  ...overrides
});

describe('MemoryScopedQueryCache', () => {
  it('normalizes roles and isolates subject, epoch and local session', () => {
    const cache = new MemoryScopedQueryCache();
    expect(cache.scopeKey(scope({ roles: ['WORKER', 'MANAGER', 'WORKER'] })))
      .toBe(cache.scopeKey(scope({ roles: ['MANAGER', 'WORKER'] })));

    cache.write(scope(), 'board', { id: 1 }, { freshForMs: 100, staleForMs: 200 }, 1_000);
    expect(cache.read(scope(), 'board', 1_050)?.value).toEqual({ id: 1 });
    expect(cache.read(scope({ authEpoch: 8 }), 'board', 1_050)).toBeNull();
    expect(cache.read(scope(), 'board', 1_050)).toBeNull();
  });

  it('distinguishes fresh, stale and expired snapshots', () => {
    const cache = new MemoryScopedQueryCache();
    cache.write(scope(), 'profile', 'value', { freshForMs: 50, staleForMs: 100 }, 1_000);
    expect(cache.read(scope(), 'profile', 1_049)).toMatchObject({ stale: false, ageMs: 49 });
    expect(cache.read(scope(), 'profile', 1_050)).toMatchObject({ stale: true, ageMs: 50 });
    expect(cache.read(scope(), 'profile', 1_100)).toBeNull();
  });

  it('coalesces revalidation and rejects late delivery after clear, including same-scope ABA', async () => {
    const cache = new MemoryScopedQueryCache();
    let resolve!: (value: string) => void;
    const loader = vi.fn(() => new Promise<string>((done) => { resolve = done; }));
    const policy = { freshForMs: 100, staleForMs: 200 };
    const first = cache.swr(scope(), 'board', loader, policy);
    const second = cache.swr(scope(), 'board', loader, policy);
    expect(loader).toHaveBeenCalledTimes(1);

    cache.clearForSecurityStatus(423);
    expect(cache.read(scope(), 'board')).toBeNull();
    resolve('late-value');
    const outcomes = await Promise.allSettled([first.revalidate!, second.revalidate!]);
    expect(outcomes).toEqual([
      expect.objectContaining({ status: 'rejected' }),
      expect.objectContaining({ status: 'rejected' })
    ]);
    expect(cache.read(scope(), 'board')).toBeNull();
  });

  it('invalidates only matching resource tags', () => {
    const cache = new MemoryScopedQueryCache();
    cache.write(scope(), 'board', 1, { freshForMs: 100, staleForMs: 200, tags: ['board'] });
    cache.write(scope(), 'profile', 2, { freshForMs: 100, staleForMs: 200, tags: ['profile'] });
    cache.invalidateTags(['board']);
    expect(cache.read(scope(), 'board')).toBeNull();
    expect(cache.read(scope(), 'profile')?.value).toBe(2);
  });

  it('passes an unauthenticated loader through without caching it', async () => {
    const cache = new MemoryScopedQueryCache();
    const context = scope({ subject: null });

    const result = cache.swr(context, 'public', async () => 7, {
      freshForMs: 100,
      staleForMs: 200
    });

    await expect(result.revalidate).resolves.toBe(7);
    expect(cache.read(context, 'public')).toBeNull();
  });
});
