import { ChangeDetectionStrategy, Component, OnInit } from '@angular/core';
import { Router } from '@angular/router';
import { IonContent, IonSpinner } from '@ionic/angular';
import { AuthService } from '../core/auth.service';

@Component({
  changeDetection: ChangeDetectionStrategy.Eager,
  selector: 'app-auth-callback',
  imports: [IonContent, IonSpinner],
  template: `
    <div class="ion-page">
      <ion-content fullscreen>
        <main class="login-screen">
          <section class="login-card" aria-labelledby="callback-title">
            <header class="login-heading">
              <img class="brand-mark" src="assets/brand/logo-o.png" width="48" height="48" alt="" />
              <h1 id="callback-title">{{ auth.status() === 'error' ? 'Войти не получилось' : 'Личный кабинет' }}</h1>
            </header>
            @if (auth.status() === 'error') {
              <p class="login-status" role="alert">{{ auth.error() || 'Попробуйте войти ещё раз.' }}</p>
              <button type="button" class="primary" (click)="retryLogin()">Повторить вход</button>
              <button type="button" class="text-action" (click)="goToLogin()">На страницу входа</button>
            } @else {
              <p class="login-progress" role="status"><ion-spinner name="crescent" aria-hidden="true" />Завершаем вход…</p>
            }
          </section>
        </main>
      </ion-content>
    </div>
  `,
  styleUrl: './auth-entry.scss'
})
export class AuthCallbackPage implements OnInit {
  constructor(
    readonly auth: AuthService,
    private readonly router: Router
  ) {}

  ngOnInit(): void {
    void this.auth.completeLoginFromCallback(window.location.href);
  }

  retryLogin(): void {
    void this.auth.login('/tabs/home');
  }

  goToLogin(): void {
    void this.router.navigateByUrl('/login', { replaceUrl: true });
  }
}
