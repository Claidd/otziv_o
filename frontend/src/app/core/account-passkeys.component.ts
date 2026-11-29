import { HttpClient, HttpContext } from '@angular/common/http';
import { SKIP_AUTH_REDIRECT_ON_401 } from './auth-http-context';
import { Component, DestroyRef, Injectable, Input, computed, effect, inject, signal, untracked } from '@angular/core';
import { NavigationEnd, Router } from '@angular/router';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { firstValueFrom, fromEvent, merge } from 'rxjs';
import { PASSKEY_PANEL_STYLES, PASSKEY_PANEL_TEMPLATE, PasskeyPanel, watchPasskeyResume, type PasskeyStatus } from '@otziv/client-common/passkeys';
import { businessDateIso, millisecondsUntilNextBusinessDay } from '../shared/business-date';
import { AuthService } from './auth.service';

@Injectable({ providedIn: 'root' })
class AccountPasskeys {
  private readonly http = inject(HttpClient);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly endpoint = '/api/me/passkeys';
  private readonly tick = signal(0);
  private readonly path = signal(this.router.navigated ? this.router.url : window.location.pathname);
  private readonly model = new PasskeyPanel({
    status: () => firstValueFrom(this.http.get<PasskeyStatus>(this.endpoint, {
      context: new HttpContext().set(SKIP_AUTH_REDIRECT_ON_401, true)
    })),
    dismiss: () => firstValueFrom(this.http.post<void>(this.endpoint + '/dismiss', {})),
    remove: id => firstValueFrom(this.http.delete<void>(this.endpoint + '/' + encodeURIComponent(id))),
    authenticate: (purpose, fromOffer) => this.auth.authenticateForPasskeys(purpose, this.router.url, fromOffer),
    month: () => businessDateIso().slice(0, 7),
    changed: () => this.tick.update(n => n + 1)
  });
  readonly panel = computed(() => { this.tick(); return this.model; }, { equal: () => false });

  constructor() {
    const destroy = inject(DestroyRef);
    const resumeEvents = merge(fromEvent(window, 'focus'), fromEvent(document, 'visibilitychange'));
    const refreshIfVisible = () => {
      if (document.visibilityState !== 'hidden') void this.model.refresh();
    };
    this.router.events.pipe(takeUntilDestroyed(destroy)).subscribe(event => {
      if (event instanceof NavigationEnd) this.path.set(event.urlAfterRedirects);
    });
    effect(onCleanup => {
      const subject = this.auth.tokenParsed?.()?.sub;
      const path = this.path().split(/[?#]/, 1)[0];
      const active = !!subject && this.protectedPath(path);
      const result = this.auth.passkeyReturn?.();
      if (active) onCleanup(watchPasskeyResume(refreshIfVisible, millisecondsUntilNextBusinessDay, resumeEvents));
      untracked(() => {
        this.model.account(active ? subject! : '');
        if (active && result) {
          this.auth.passkeyReturn.set(null);
          if (result.subject === subject) {
            this.model.returned(result, path === '/' || path === '/cabinet');
            return;
          }
        }
        if (active) refreshIfVisible();
      });
    });
  }

  private protectedPath(path: string): boolean {
    return path === '/' || /^\/(?:admin|cabinet|manager|operator|orders|worker|performer|training|leads|companies)(?:\/|$)/.test(path);
  }
}

@Component({
  selector: 'app-account-passkeys',
  template: PASSKEY_PANEL_TEMPLATE,
  styles: [PASSKEY_PANEL_STYLES]
})
export class AccountPasskeysComponent {
  @Input() settings = false;
  readonly panel = inject(AccountPasskeys).panel;
}
