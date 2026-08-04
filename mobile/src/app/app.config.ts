import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { ApplicationConfig, provideBrowserGlobalErrorListeners, provideAppInitializer, inject } from '@angular/core';
import { provideRouter } from '@angular/router';
import { RouteReuseStrategy } from '@angular/router';
import { provideIonicAngular, IonicRouteStrategy } from '@ionic/angular/standalone';

import { routes } from './app.routes';
import { authInterceptor } from './core/auth.interceptor';
import { mobileTelemetryInterceptor } from './core/mobile-telemetry.interceptor';
import { AuthService } from './core/auth.service';
import { MobileNativeService } from './core/mobile-native.service';
import { captureReviewCapabilityToken } from './core/review-capability-token';
import { PerformanceRumService } from './core/performance-rum.service';

// Capture before authentication initialization can normalize the URL fragment.
captureReviewCapabilityToken();

export const appConfig: ApplicationConfig = {
  providers: [
    provideBrowserGlobalErrorListeners(),
    provideIonicAngular(),
    { provide: RouteReuseStrategy, useClass: IonicRouteStrategy },
    provideRouter(routes),
    provideHttpClient(withInterceptors([mobileTelemetryInterceptor, authInterceptor])),
    provideAppInitializer(() => {
      // Native telemetry is mandatory for worker network-access enforcement.
      // Start it before the first awaited auth/storage operation so the first
      // API request does not pay this plugin initialization serially.
      inject(MobileNativeService).initialize();
      inject(PerformanceRumService);
      return inject(AuthService).init();
    })
  ]
};
