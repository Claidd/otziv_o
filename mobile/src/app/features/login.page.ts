import { ChangeDetectionStrategy, Component, OnInit, computed, effect, signal } from '@angular/core';
import { ActivatedRoute, Router } from '@angular/router';
import { IonContent, IonSpinner } from '@ionic/angular';
import { AuthService } from '../core/auth.service';

@Component({
  changeDetection: ChangeDetectionStrategy.Eager,
  selector: 'app-login',
  imports: [IonContent, IonSpinner],
  template: `
    <div class="ion-page">
      <ion-content fullscreen>
        <main class="login-screen">
          <section class="login-card" aria-labelledby="login-title">
            <header class="login-heading">
              <img class="brand-mark" src="assets/brand/logo-o.png" width="48" height="48" alt="" />
              <div>
                <h1 id="login-title">Компания О!</h1>
                <p>Личный кабинет команды</p>
              </div>
            </header>

            @if (auth.status() === 'retrying' || (auth.status() === 'refreshing' && auth.tokens())) {
              <p class="login-status" role="status">Сессия сохранена. Проверьте подключение к интернету.</p>
              <button type="button" class="primary" (click)="retrySession()" [disabled]="busy()">
                @if (busy()) { <ion-spinner name="crescent" aria-hidden="true" /> }
                Повторить подключение
              </button>
            } @else if (redirecting()) {
              <p class="login-progress" role="status"><ion-spinner name="crescent" aria-hidden="true" />Открываем страницу входа…</p>
            } @else {
              @if (auth.error()) { <p class="login-status" role="alert">{{ auth.error() }}</p> }
              <button type="button" class="primary" (click)="login()" [disabled]="busy()">
                @if (busy()) { <ion-spinner name="crescent" aria-hidden="true" /> }
                {{ auth.error() ? 'Повторить вход' : 'Войти' }}
              </button>
            }
          </section>
        </main>
      </ion-content>
    </div>
  `,
  styleUrl: './auth-entry.scss'
})
export class LoginPage implements OnInit {
  private autoLoginStarted = false;

  readonly busy = computed(() => this.auth.status() === 'initializing' || this.auth.status() === 'refreshing');
  readonly redirecting = signal(true);

  constructor(
    readonly auth: AuthService,
    private readonly router: Router,
    private readonly route: ActivatedRoute
  ) {
    effect(() => {
      if (this.auth.status() === 'authenticated') {
        void this.router.navigateByUrl(this.targetUrl(), { replaceUrl: true });
      }
    });

    if (this.auth.isAuthenticated()) {
      void this.router.navigateByUrl(this.targetUrl(), { replaceUrl: true });
    }
  }

  ngOnInit(): void {
    if (this.auth.isAuthenticated() || this.auth.error()) {
      this.redirecting.set(false);
      return;
    }

    if (this.isManualLogin()) {
      this.redirecting.set(false);
      return;
    }

    setTimeout(() => this.startAutoLogin(), 250);
  }

  login(): void {
    void this.startAutoLogin();
  }

  retrySession(): void {
    void this.auth.refreshTokens();
  }

  private startAutoLogin(): void {
    if (this.autoLoginStarted || this.auth.isAuthenticated()) {
      return;
    }

    this.autoLoginStarted = true;
    this.redirecting.set(true);
    window.setTimeout(() => {
      if (this.autoLoginStarted && !this.auth.isAuthenticated()) {
        this.autoLoginStarted = false;
        this.redirecting.set(false);
      }
    }, 12_000);
    void this.auth.login(this.targetUrl()).catch((error: unknown) => {
      this.autoLoginStarted = false;
      this.redirecting.set(false);
      this.auth.error.set(error instanceof Error ? error.message : 'Не удалось открыть страницу входа.');
    });
  }

  private targetUrl(): string {
    const target = this.route.snapshot.queryParamMap.get('target');
    return target?.startsWith('/') ? target : '/tabs/home';
  }

  private isManualLogin(): boolean {
    const params = this.route.snapshot.queryParamMap;
    return params.has('loggedOut') || params.get('auto') === '0';
  }
}
