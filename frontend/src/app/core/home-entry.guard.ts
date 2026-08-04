import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { AuthService } from './auth.service';

/** Redirects admin users before the large Home component is downloaded. */
export const homeEntryGuard: CanActivateFn = () => {
  const auth = inject(AuthService);
  if (auth.isAuthenticated() && auth.hasAnyRealmRole(['ADMIN', 'OWNER'])) {
    return inject(Router).createUrlTree(['/admin/analyse']);
  }
  return true;
};
