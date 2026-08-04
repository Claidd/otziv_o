import { TestBed } from '@angular/core/testing';
import { Router, UrlTree } from '@angular/router';
import { AuthService } from './auth.service';
import { homeEntryGuard } from './home-entry.guard';

describe('homeEntryGuard', () => {
  it('redirects authenticated admin before Home activation', () => {
    const target = {} as UrlTree;
    const router = { createUrlTree: vi.fn(() => target) };
    const auth = {
      isAuthenticated: vi.fn(() => true),
      hasAnyRealmRole: vi.fn(() => true)
    };
    TestBed.configureTestingModule({ providers: [
      { provide: AuthService, useValue: auth },
      { provide: Router, useValue: router }
    ] });

    const result = TestBed.runInInjectionContext(() => homeEntryGuard({} as never, {} as never));

    expect(result).toBe(target);
    expect(router.createUrlTree).toHaveBeenCalledWith(['/admin/analyse']);
  });

  it('keeps public and non-admin Home navigation unchanged', () => {
    const auth = {
      isAuthenticated: vi.fn(() => false),
      hasAnyRealmRole: vi.fn(() => false)
    };
    TestBed.configureTestingModule({ providers: [{ provide: AuthService, useValue: auth }] });
    expect(TestBed.runInInjectionContext(() => homeEntryGuard({} as never, {} as never))).toBe(true);
  });
});
