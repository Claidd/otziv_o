import { Injectable } from '@angular/core';
import { catchError, defer, EMPTY, filter, finalize, Observable, of, shareReplay, Subject, takeUntil, tap, throwError } from 'rxjs';
import { MemoryScopedQueryCache, type QueryCachePolicy, type ScopedAuthContext } from './scoped-query-cache';

@Injectable({ providedIn: 'root' })
export class QueryCacheService extends MemoryScopedQueryCache {
  private readonly observableInFlight = new Map<string, Observable<unknown>>();
  private securityReset = new Subject<void>();

  query<T>(
    context: ScopedAuthContext | null,
    queryKey: string,
    loader: () => Observable<T>,
    policy: QueryCachePolicy,
    forceRefresh = false
  ): Observable<T> {
    if (!context || !this.scopeKey(context)) return loader();
    const snapshot = this.read<T>(context, queryKey);
    const generation = this.generation();
    if (snapshot && !snapshot.stale && !forceRefresh) {
      return defer(() => this.generation() === generation ? of(snapshot.value) : EMPTY).pipe(
        takeUntil(this.securityReset),
        filter(() => this.generation() === generation)
      );
    }
    const request = defer(() => this.generation() === generation
      ? this.coalescedRequest(context, queryKey, loader, policy, generation)
      : EMPTY
    ).pipe(
      takeUntil(this.securityReset),
      filter(() => this.generation() === generation)
    );
    const result = snapshot && !forceRefresh
      ? request.pipe(catchError((error) => this.isSecurityError(error)
          ? throwError(() => error)
          : of(snapshot.value)))
      : request;
    return result.pipe(
      takeUntil(this.securityReset),
      filter(() => this.generation() === generation)
    );
  }

  protected override onGenerationChanged(reason?: unknown): void {
    this.observableInFlight.clear();
    const reset = this.securityReset;
    this.securityReset = new Subject<void>();
    if (reason === undefined) {
      reset.next();
      reset.complete();
      return;
    }
    // Preserve the triggering HttpErrorResponse. Completing the stream here
    // would make toPromise() resolve as an apparently successful undefined.
    reset.error(reason);
  }

  private coalescedRequest<T>(
    context: ScopedAuthContext,
    queryKey: string,
    loader: () => Observable<T>,
    policy: QueryCachePolicy,
    expectedGeneration: number
  ): Observable<T> {
    const requestKey = `${this.scopeKey(context)}::${queryKey}`;
    let request = this.observableInFlight.get(requestKey) as Observable<T> | undefined;
    if (!request) {
      request = defer(loader).pipe(
        takeUntil(this.securityReset),
        filter(() => this.generation() === expectedGeneration),
        tap((value) => {
          if (this.generation() === expectedGeneration) this.write(context, queryKey, value, policy);
        }),
        finalize(() => {
          if (this.observableInFlight.get(requestKey) === request) this.observableInFlight.delete(requestKey);
        }),
        shareReplay({ bufferSize: 1, refCount: true })
      );
      this.observableInFlight.set(requestKey, request);
    }
    return request;
  }

  private isSecurityError(error: unknown): boolean {
    const status = typeof error === 'object' && error !== null
      ? (error as { status?: unknown }).status
      : null;
    return status === 401 || status === 403 || status === 423;
  }
}
