import { PaperInvoiceDialogComponent } from './shared/paper-invoice-dialog.component';
import { AccountPasskeysComponent } from './core/account-passkeys.component';
import { ChangeDetectionStrategy } from '@angular/core';
import { Component, effect, inject } from '@angular/core';
import { IonApp, IonRouterOutlet } from '@ionic/angular';
import { AuthService } from './core/auth.service';
import { MobileNativeService } from './core/mobile-native.service';
import { MobilePushService } from './core/mobile-push.service';
import { MobileConfirmHostComponent } from './shared/mobile-confirm-host.component';
import { MobileNativeStatusComponent } from './shared/mobile-native-status.component';
import { MobileUpdateHostComponent } from './shared/mobile-update-host.component';
import { MobileUpdateService } from './core/mobile-update.service';
import { MobileThemeService } from './shared/mobile-theme.service';

@Component({
  changeDetection: ChangeDetectionStrategy.Eager,
  selector: 'app-root',
  imports: [AccountPasskeysComponent, PaperInvoiceDialogComponent, IonApp, IonRouterOutlet, MobileConfirmHostComponent, MobileNativeStatusComponent, MobileUpdateHostComponent],
  template: `
    <ion-app>
      <app-paper-invoice-dialog />
      <ion-router-outlet />
      <app-account-passkeys />
      <app-mobile-confirm-host />
      <app-mobile-native-status />
      <app-mobile-update-host />
    </ion-app>
  `,
  styles: []
})
export class App {
  private readonly auth = inject(AuthService);
  private readonly mobileTheme = inject(MobileThemeService);
  private readonly mobileNative = inject(MobileNativeService);
  private readonly mobilePush = inject(MobilePushService);
  private readonly mobileUpdate = inject(MobileUpdateService);

  private readonly pushRegistration = effect(() => {
    if (this.auth.status() === 'authenticated') {
      void this.mobilePush.register();
    }
  });

  constructor() {
    this.mobileNative.initialize();
    this.mobileUpdate.initialize();
  }
}
