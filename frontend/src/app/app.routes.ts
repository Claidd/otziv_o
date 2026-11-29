import { inject } from '@angular/core';
import { CanActivateFn, Router, Routes } from '@angular/router';
import type { UrlMatchResult, UrlSegment } from '@angular/router';
import { roleGuard } from './core/role.guard';
import { AuthService } from './core/auth.service';

/** «Справочники» ask before leaving with unsaved edits: the page itself knows what is unsaved. */
export const confirmLeaveDictionaries = (component: { confirmLeavePage?: () => boolean } | null): boolean =>
  component?.confirmLeavePage?.() ?? true;

const REVIEW_SHORT_LINK_PATTERN = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export function reviewShortLinkMatcher(segments: UrlSegment[]): UrlMatchResult | null {
  if (segments.length !== 1 || !REVIEW_SHORT_LINK_PATTERN.test(segments[0].path)) {
    return null;
  }

  return {
    consumed: segments,
    posParams: {
      orderDetailId: segments[0]
    }
  };
}

const loadHome = () => import('./features/home/home.component').then(m => m.HomeComponent);

const homeLanding: CanActivateFn = () => {
  const auth = inject(AuthService);
  return auth.isAuthenticated() && auth.hasAnyRealmRole(['ADMIN', 'OWNER'])
    ? inject(Router).createUrlTree(['/admin/analyse'])
    : true;
};

export const routes: Routes = [
  {
    path: '',
    pathMatch: 'full',
    canActivate: [homeLanding],
    loadComponent: loadHome
  },
  {
    path: 'cabinet',
    pathMatch: 'full',
    canActivate: [roleGuard],
    loadComponent: loadHome
  },
  {
    path: 'services',
    loadComponent: () => import('./features/public/public-page.component')
      .then((m) => m.PublicPageComponent),
    data: { page: 'services' }
  },
  {
    path: 'prices',
    loadComponent: () => import('./features/public/public-page.component')
      .then((m) => m.PublicPageComponent),
    data: { page: 'prices' }
  },
  {
    path: 'payment',
    loadComponent: () => import('./features/public/public-page.component')
      .then((m) => m.PublicPageComponent),
    data: { page: 'payment' }
  },
  {
    path: 'refund',
    loadComponent: () => import('./features/public/public-page.component')
      .then((m) => m.PublicPageComponent),
    data: { page: 'refund' }
  },
  {
    path: 'offer',
    loadComponent: () => import('./features/public/public-page.component')
      .then((m) => m.PublicPageComponent),
    data: { page: 'offer' }
  },
  {
    path: 'privacy',
    loadComponent: () => import('./features/public/public-page.component')
      .then((m) => m.PublicPageComponent),
    data: { page: 'privacy' }
  },
  {
    path: 'contacts',
    loadComponent: () => import('./features/public/public-page.component')
      .then((m) => m.PublicPageComponent),
    data: { page: 'contacts' }
  },
  {
    path: 'receipt-consent',
    loadComponent: () => import('./features/public/public-page.component')
      .then((m) => m.PublicPageComponent),
    data: { page: 'receiptConsent' }
  },
  {
    path: 'pay/success',
    loadComponent: () => import('./features/pay/pay-result.component')
      .then((m) => m.PayResultComponent),
    data: { result: 'success' }
  },
  {
    path: 'pay/fail',
    loadComponent: () => import('./features/pay/pay-result.component')
      .then((m) => m.PayResultComponent),
    data: { result: 'fail' }
  },
  {
    path: 'pay/group/:token',
    loadComponent: () => import('./features/pay/pay-group-page.component')
      .then((m) => m.PayGroupPageComponent)
  },
  {
    path: 'pay/:token',
    loadComponent: () => import('./features/pay/pay-page.component')
      .then((m) => m.PayPageComponent)
  },
  {
    path: 'pay',
    loadComponent: () => import('./features/public/public-page.component')
      .then((m) => m.PublicPageComponent),
    data: { page: 'pay' }
  },
  {
    path: 'uslugi',
    redirectTo: 'services',
    pathMatch: 'full'
  },
  {
    path: 'tarify',
    redirectTo: 'prices',
    pathMatch: 'full'
  },
  {
    path: 'oplata',
    redirectTo: 'payment',
    pathMatch: 'full'
  },
  {
    path: 'vozvrat',
    redirectTo: 'refund',
    pathMatch: 'full'
  },
  {
    path: 'oferta',
    redirectTo: 'offer',
    pathMatch: 'full'
  },
  {
    path: 'politika',
    redirectTo: 'privacy',
    pathMatch: 'full'
  },
  {
    path: 'kontakty',
    redirectTo: 'contacts',
    pathMatch: 'full'
  },
  {
    path: 'register-client',
    loadComponent: () => import('./features/auth/register-client.component')
      .then((m) => m.RegisterClientComponent)
  },
  {
    path: 'register-performer',
    loadComponent: () => import('./features/auth/register-performer.component')
      .then((m) => m.RegisterPerformerComponent)
  },
  {
    path: 'auth/restart',
    loadComponent: () => import('./features/auth/auth-restart.component')
      .then((m) => m.AuthRestartComponent)
  },
  {
    path: 'leads',
    loadComponent: () => import('./features/leads/leads-board.component')
      .then((m) => m.LeadsBoardComponent),
    canActivate: [roleGuard],
    data: {
      roles: ['ADMIN', 'OWNER', 'MANAGER', 'MARKETOLOG']
    }
  },
  {
    path: 'operator',
    loadComponent: () => import('./features/operator/operator-board.component')
      .then((m) => m.OperatorBoardComponent),
    canActivate: [roleGuard],
    data: {
      roles: ['ADMIN', 'OWNER', 'OPERATOR']
    }
  },
  {
    path: 'orders/:companyId/:orderId',
    loadComponent: () => import('./features/manager/order-details.component')
      .then((m) => m.OrderDetailsComponent),
    canActivate: [roleGuard],
    data: {
      roles: ['ADMIN', 'OWNER', 'MANAGER', 'WORKER']
    }
  },
  {
    path: 'companies',
    loadComponent: () => import('./features/manager/manager-board.component')
      .then((m) => m.ManagerBoardComponent),
    canActivate: [roleGuard],
    data: {
      roles: ['ADMIN', 'OWNER', 'MANAGER'],
      managerSection: 'companies'
    }
  },
  {
    path: 'orders',
    loadComponent: () => import('./features/manager/manager-board.component')
      .then((m) => m.ManagerBoardComponent),
    canActivate: [roleGuard],
    data: {
      roles: ['ADMIN', 'OWNER', 'MANAGER'],
      managerSection: 'orders'
    }
  },
  {
    path: 'manager',
    loadComponent: () => import('./features/manager/manager-board.component')
      .then((m) => m.ManagerBoardComponent),
    canActivate: [roleGuard],
    data: {
      roles: ['ADMIN', 'OWNER', 'MANAGER']
    }
  },
  {
    path: 'manager/archive',
    loadComponent: () => import('./features/manager/manager-archive.component')
      .then((m) => m.ManagerArchiveComponent),
    canActivate: [roleGuard],
    data: {
      roles: ['ADMIN', 'OWNER', 'MANAGER']
    }
  },
  {
    path: 'manager/common-billing',
    loadComponent: () => import('./features/admin/common-billing/common-billing.component')
      .then((m) => m.CommonBillingComponent),
    canActivate: [roleGuard],
    data: {
      roles: ['ADMIN', 'OWNER', 'MANAGER']
    }
  },
  {
    path: 'manager/orders/:companyId/:orderId',
    loadComponent: () => import('./features/manager/order-details.component')
      .then((m) => m.OrderDetailsComponent),
    canActivate: [roleGuard],
    data: {
      roles: ['ADMIN', 'OWNER', 'MANAGER', 'WORKER']
    }
  },
  {
    path: 'worker/risk',
    loadComponent: () => import('./features/worker/worker-board.component')
      .then((m) => m.WorkerBoardComponent),
    canActivate: [roleGuard],
    data: {
      roles: ['ADMIN', 'OWNER', 'MANAGER'],
      workerTab: 'risk'
    }
  },
  {
    path: 'worker',
    loadComponent: () => import('./features/worker/worker-board.component')
      .then((m) => m.WorkerBoardComponent),
    canActivate: [roleGuard],
    data: {
      roles: ['ADMIN', 'OWNER', 'MANAGER', 'WORKER']
    }
  },
  {
    path: 'performer',
    loadComponent: () => import('./features/performer/performer-board.component')
      .then((m) => m.PerformerBoardComponent),
    canActivate: [roleGuard],
    data: {
      roles: ['ADMIN', 'OWNER', 'MANAGER', 'PERFORMER']
    }
  },
  {
    path: 'training',
    loadComponent: () => import('./features/training/training.component')
      .then((m) => m.TrainingComponent),
    canActivate: [roleGuard],
    data: {
      roles: ['ADMIN', 'OWNER', 'MANAGER', 'WORKER']
    }
  },
  {
    path: 'admin/team',
    loadComponent: () => import('./features/cabinet/team.component')
      .then((m) => m.TeamComponent),
    canActivate: [roleGuard],
    data: {
      roles: ['ADMIN', 'OWNER', 'MANAGER']
    }
  },
  {
    path: 'admin/score',
    loadComponent: () => import('./features/cabinet/score.component')
      .then((m) => m.ScoreComponent),
    canActivate: [roleGuard],
    data: {
      roles: ['ADMIN', 'OWNER']
    }
  },
  {
    path: 'cabinet/telegram',
    loadComponent: () => import('./features/cabinet/telegram-bind.component')
      .then((m) => m.TelegramBindComponent),
    canActivate: [roleGuard],
    data: {
      roles: ['ADMIN', 'OWNER', 'MANAGER', 'WORKER', 'OPERATOR', 'MARKETOLOG']
    }
  },
  {
    path: 'cabinet/whatsapp',
    loadComponent: () => import('./features/cabinet/whatsapp-bind.component')
      .then((m) => m.WhatsAppBindComponent),
    canActivate: [roleGuard],
    data: {
      roles: ['MANAGER']
    }
  },
  {
    path: 'cabinet/manager-control',
    loadComponent: () => import('./features/admin/manager-control/manager-control.component')
      .then((m) => m.ManagerControlComponent),
    canActivate: [roleGuard],
    data: {
      roles: ['MANAGER'],
      personalControl: true
    }
  },
  {
    path: 'admin/analyse',
    loadComponent: () => import('./features/cabinet/admin-analytics.component')
      .then((m) => m.AdminAnalyticsComponent),
    canActivate: [roleGuard],
    data: {
      roles: ['ADMIN', 'OWNER']
    }
  },
  {
    path: 'admin/archive',
    loadComponent: () => import('./features/admin/archive-admin.component')
      .then((m) => m.ArchiveAdminComponent),
    canActivate: [roleGuard],
    data: {
      roles: ['ADMIN', 'OWNER']
    }
  },
  {
    path: 'admin/manager-control/:managerId',
    loadComponent: () => import('./features/admin/manager-control/manager-control.component')
      .then((m) => m.ManagerControlComponent),
    canActivate: [roleGuard],
    data: {
      roles: ['ADMIN', 'OWNER']
    }
  },
  {
    path: 'admin/manager-control',
    loadComponent: () => import('./features/admin/manager-control/manager-control.component')
      .then((m) => m.ManagerControlComponent),
    canActivate: [roleGuard],
    data: {
      roles: ['ADMIN', 'OWNER']
    }
  },
  {
    path: 'admin/notification-media',
    loadComponent: () => import('./features/admin/notification-media/notification-media.component')
      .then((m) => m.NotificationMediaComponent),
    canActivate: [roleGuard],
    data: { roles: ['ADMIN', 'OWNER'] }
  },
  {
    path: 'admin/performers',
    loadComponent: () => import('./features/admin/performers/admin-performers.component')
      .then((m) => m.AdminPerformersComponent),
    canActivate: [roleGuard],
    data: {
      roles: ['ADMIN', 'OWNER', 'MANAGER']
    }
  },
  {
    path: 'admin/bank-payments',
    loadComponent: () => import('./features/admin/tbank-payments/tbank-payments.component')
      .then((m) => m.TbankPaymentsComponent),
    canActivate: [roleGuard],
    data: {
      roles: ['ADMIN', 'OWNER']
    }
  },
  {
    path: 'admin/tbank-payments',
    redirectTo: 'admin/bank-payments',
    pathMatch: 'full'
  },
  {
    path: 'admin/common-billing',
    loadComponent: () => import('./features/admin/common-billing/common-billing.component')
      .then((m) => m.CommonBillingComponent),
    canActivate: [roleGuard],
    data: {
      roles: ['ADMIN', 'OWNER']
    }
  },
  {
    path: 'admin/reputation-ai',
    loadComponent: () => import('./features/admin/reputation-ai/reputation-ai.component')
      .then((m) => m.ReputationAiComponent),
    canActivate: [roleGuard],
    data: {
      roles: ['ADMIN', 'OWNER']
    }
  },
  {
    path: 'admin/user-info/:userId',
    loadComponent: () => import('./features/cabinet/user-info.component')
      .then((m) => m.UserInfoComponent),
    canActivate: [roleGuard],
    data: {
      roles: ['ADMIN', 'OWNER']
    }
  },
  {
    path: 'review/editReviews/:orderDetailId',
    loadComponent: () => import('./features/review-check/review-check.component')
      .then((m) => m.ReviewCheckComponent)
  },
  {
    path: 'review/c',
    loadComponent: () => import('./features/review-check/review-check.component')
      .then((m) => m.ReviewCheckComponent)
  },
  {
    matcher: reviewShortLinkMatcher,
    loadComponent: () => import('./features/review-check/review-check.component')
      .then((m) => m.ReviewCheckComponent)
  },
  {
    path: 'admin/cities',
    loadComponent: () => import('./features/admin/cities/admin-cities.component')
      .then((m) => m.AdminCitiesComponent),
    canActivate: [roleGuard],
    data: {
      roles: ['ADMIN', 'OWNER']
    }
  },
  {
    path: 'admin/dictionaries/accounts/:botId/browser',
    loadComponent: () => import('./features/admin/dictionaries/bot-browser.component')
      .then((m) => m.BotBrowserComponent),
    canActivate: [roleGuard],
    data: {
      roles: ['ADMIN', 'OWNER', 'MANAGER', 'WORKER']
    }
  },
  {
    path: 'admin/dictionaries/phones',
    loadComponent: () => import('./features/admin/dictionaries/admin-dictionaries.component')
      .then((m) => m.AdminDictionariesComponent),
    canActivate: [roleGuard],
    canDeactivate: [confirmLeaveDictionaries],
    data: {
      roles: ['ADMIN', 'OWNER'],
      initialTab: 'phones'
    }
  },
  {
    path: 'admin/company-contacts',
    loadComponent: () => import('./features/admin/company-contacts/company-contacts.component').then(m => m.CompanyContactsComponent),
    canActivate: [roleGuard],
    data: { roles: ['ADMIN', 'OWNER'] }
  },
  {
    path: 'admin/dictionaries',
    loadComponent: () => import('./features/admin/dictionaries/admin-dictionaries.component')
      .then((m) => m.AdminDictionariesComponent),
    canActivate: [roleGuard],
    canDeactivate: [confirmLeaveDictionaries],
    data: {
      roles: ['ADMIN', 'OWNER', 'MANAGER']
    }
  },
  {
    path: 'admin/mobile-update',
    loadComponent: () => import('./features/admin/mobile-update/mobile-update.component')
      .then((m) => m.MobileUpdateComponent),
    canActivate: [roleGuard],
    data: {
      roles: ['ADMIN', 'OWNER']
    }
  },
  {
    path: 'admin/workload-monitor',
    loadComponent: () => import('./features/admin/workload-shadow/workload-shadow.component')
      .then((m) => m.WorkloadShadowComponent),
    canActivate: [roleGuard],
    data: {
      roles: ['ADMIN', 'OWNER']
    }
  },
  {
    path: 'admin/users',
    loadComponent: () => import('./features/admin/users/users-admin.component')
      .then((m) => m.UsersAdminComponent),
    canActivate: [roleGuard],
    data: {
      roles: ['ADMIN', 'OWNER']
    }
  },
  {
    path: 'admin/users/new',
    loadComponent: () => import('./features/admin/users/user-create.component')
      .then((m) => m.UserCreateComponent),
    canActivate: [roleGuard],
    data: {
      roles: ['ADMIN', 'OWNER']
    }
  },
  {
    path: 'admin/client-offers',
    loadComponent: () => import('./features/admin/client-offers/client-offers.component').then(m => m.ClientOffersComponent),
    canActivate: [roleGuard],
    data: { roles: ['ADMIN', 'OWNER'] }
  },
  {
    path: '**',
    loadComponent: () => import('./features/public/not-found.component')
      .then((m) => m.NotFoundComponent)
  }
];
