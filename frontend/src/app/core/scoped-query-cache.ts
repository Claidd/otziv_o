export interface ScopedAuthContext {
  subject: string | null | undefined;
  authEpoch?: string | number | null;
  roles: readonly string[];
  sessionGeneration: number;
}

export interface QueryCachePolicy {
  freshForMs: number;
  staleForMs: number;
  tags?: readonly string[];
}

export interface ScopedQuerySnapshot<T> {
  value: T;
  stale: boolean;
  ageMs: number;
}

export interface ScopedSWRResult<T> {
  cached: ScopedQuerySnapshot<T> | null;
  revalidate: Promise<T> | null;
}

export class ScopedQueryCacheInvalidatedError extends Error {
  constructor() {
    super('Authenticated query cache scope was invalidated');
    this.name = 'ScopedQueryCacheInvalidatedError';
  }
}

interface QueryCacheEntry<T> {
  value: T;
  storedAt: number;
  freshUntil: number;
  staleUntil: number;
  tags: ReadonlySet<string>;
}

/**
 * In-memory-only cache for authenticated GET snapshots.
 *
 * The cache intentionally owns a single authentication scope at a time. A
 * subject, auth epoch, role or local session change drops every entry before
 * another lookup can observe it. Callers must never put mutations, secrets,
 * payment payloads or capability responses in this cache.
 */
export class MemoryScopedQueryCache {
  private readonly maxEntries = 256;
  private activeScope: string | null = null;
  private revision = 0;
  private readonly entries = new Map<string, QueryCacheEntry<unknown>>();
  private readonly inFlight = new Map<string, Promise<unknown>>();

  scopeKey(context: ScopedAuthContext | null | undefined): string | null {
    if (!context) {
      return null;
    }
    const subject = context.subject?.trim();
    if (!subject) {
      return null;
    }
    const epoch = context?.authEpoch == null ? 'no-epoch' : String(context.authEpoch);
    const roles = [...new Set(context.roles)].sort().join(',');
    return [subject, epoch, roles, String(context.sessionGeneration)].join('|');
  }

  read<T>(context: ScopedAuthContext, queryKey: string, now = Date.now()): ScopedQuerySnapshot<T> | null {
    const scopedKey = this.prepareKey(context, queryKey);
    if (!scopedKey) {
      return null;
    }
    const entry = this.entries.get(scopedKey) as QueryCacheEntry<T> | undefined;
    if (!entry) {
      return null;
    }
    if (entry.staleUntil <= now) {
      this.entries.delete(scopedKey);
      return null;
    }
    return {
      value: entry.value,
      stale: entry.freshUntil <= now,
      ageMs: Math.max(0, now - entry.storedAt)
    };
  }

  write<T>(
    context: ScopedAuthContext,
    queryKey: string,
    value: T,
    policy: QueryCachePolicy,
    now = Date.now()
  ): void {
    const scopedKey = this.prepareKey(context, queryKey);
    if (!scopedKey) {
      return;
    }
    const freshForMs = Math.max(0, policy.freshForMs);
    const staleForMs = Math.max(freshForMs, policy.staleForMs);
    for (const [key, entry] of this.entries) {
      if (entry.staleUntil <= now) this.entries.delete(key);
    }
    this.entries.delete(scopedKey);
    this.entries.set(scopedKey, {
      value,
      storedAt: now,
      freshUntil: now + freshForMs,
      staleUntil: now + staleForMs,
      tags: new Set(policy.tags ?? [])
    });
    while (this.entries.size > this.maxEntries) {
      const oldestKey = this.entries.keys().next().value;
      if (oldestKey === undefined) break;
      this.entries.delete(oldestKey);
    }
  }

  swr<T>(
    context: ScopedAuthContext,
    queryKey: string,
    loader: () => Promise<T>,
    policy: QueryCachePolicy,
    forceRefresh = false,
    now = Date.now()
  ): ScopedSWRResult<T> {
    const expectedScope = this.scopeKey(context);
    if (expectedScope === null) {
      return { cached: null, revalidate: loader() };
    }
    const snapshot = this.read<T>(context, queryKey, now);
    const cached = forceRefresh ? null : snapshot;
    if (cached && !cached.stale) {
      return { cached, revalidate: null };
    }
    const sharedRequest = this.coalesce(context, queryKey, loader);
    const expectedRevision = this.revision;
    const revalidate = sharedRequest
      .then((value) => {
        if (this.activeScope !== expectedScope
          || this.scopeKey(context) !== expectedScope
          || this.revision !== expectedRevision) {
          throw new ScopedQueryCacheInvalidatedError();
        }
        this.write(context, queryKey, value, policy);
        return value;
      });
    return { cached, revalidate };
  }

  invalidateTags(tags: readonly string[]): void {
    if (tags.length === 0) {
      return;
    }
    const wanted = new Set(tags);
    for (const [key, entry] of this.entries) {
      if ([...entry.tags].some((tag) => wanted.has(tag))) {
        this.entries.delete(key);
      }
    }
    // A mutation invalidates matching completed entries and fences every
    // older in-flight read. Unrelated completed snapshots remain reusable.
    this.revision += 1;
    this.inFlight.clear();
    this.onGenerationChanged();
  }

  clearForSecurityStatus(status: number, reason?: unknown): void {
    if (status === 401 || status === 403 || status === 423) {
      this.reset(reason);
    }
  }

  clear(): void {
    this.reset();
  }

  private reset(reason?: unknown): void {
    this.revision += 1;
    this.activeScope = null;
    this.entries.clear();
    this.inFlight.clear();
    this.onGenerationChanged(reason);
  }

  generation(): number {
    return this.revision;
  }

  protected onGenerationChanged(_reason?: unknown): void {
    // Observable adapters override this hook to cancel their own in-flight
    // transports whenever the base cache advances its security generation.
  }

  private coalesce<T>(context: ScopedAuthContext, queryKey: string, loader: () => Promise<T>): Promise<T> {
    const scopedKey = this.prepareKey(context, queryKey);
    if (!scopedKey) {
      return loader();
    }
    const existing = this.inFlight.get(scopedKey) as Promise<T> | undefined;
    if (existing) {
      return existing;
    }
    const request = loader().finally(() => {
      if (this.inFlight.get(scopedKey) === request) {
        this.inFlight.delete(scopedKey);
      }
    });
    this.inFlight.set(scopedKey, request);
    return request;
  }

  private prepareKey(context: ScopedAuthContext, queryKey: string): string | null {
    const scope = this.scopeKey(context);
    if (!scope) {
      return null;
    }
    if (scope !== this.activeScope) {
      this.revision += 1;
      this.entries.clear();
      this.inFlight.clear();
      this.activeScope = scope;
      this.onGenerationChanged();
    }
    return `${scope}::${queryKey}`;
  }
}
