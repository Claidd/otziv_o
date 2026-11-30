import { ChangeDetectionStrategy } from '@angular/core';
import { inject } from '@angular/core';
import { OrderPaymentApi } from '../core/order-payment.api';
import { PaymentAdministrationApi } from '../core/payment-administration.api';
import { PaymentConfigurationApi } from '../core/payment-configuration.api';
import { ManualPaymentTasksApi } from '../core/manual-payment-tasks.api';
import { Component, OnDestroy, OnInit, ViewChild, computed, signal } from '@angular/core';
import { EditorSession } from '../core/editor-session';
import { FormsModule } from '@angular/forms';
import {
  IonContent,
  IonModal,
  IonRefresher,
  IonRefresherContent,
  RefresherCustomEvent
} from '@ionic/angular';
import { firstValueFrom, forkJoin, of } from 'rxjs';
import {
  AdminPaymentLinkResponse,
  AdminPaymentLinkSummaryResponse,
  AdminPaymentLinksPageResponse,
  ManualPaymentRecipientMonthlySummaryItem,
  ManualPaymentRecipientMonthlySummaryResponse,
  ManualPaymentTaskAccountingTargetOption,
  ManualPaymentTaskResponse,
  ManualPaymentTaskStatus,
  ManualPaymentType,
  ManagerPaymentProfileResponse,
  ManagerPaymentProfileAssignmentRequest,
  PaymentLinkListSource,
  PaymentInstructionSource,
  PaymentPolicy,
  PaymentProfilePolicyRequest,
  PaymentProfileResponse,
  TbankPaymentPageMode,
  TbankPaymentStatus,
  TbankRuntimeMode,
  TbankRuntimeSettings,
  UpdateTbankRuntimeSettingsRequest
} from '../core/api.service';
import { MobileHeaderComponent } from '../shared/mobile-header.component';
import { MobileBottomPagerComponent } from '../shared/mobile-bottom-pager.component';
import { MobileConfirmService } from '../shared/mobile-confirm.service';
import { paymentLinkStatusLabel } from '../shared/payment-link-status-label';
import { isBankPaymentInstructionSource } from '../shared/bank-payment-source';
import { MobileExternalLinkService } from '../shared/mobile-external-link.service';
import { paymentTargetForUpdate } from '../shared/payment-navigation';
import { MobileRemindersComponent } from '../shared/mobile-reminders.component';
import { MobileSearchBarComponent } from '../shared/mobile-search-bar.component';
import { MobileStatusSliderComponent, type MobileStatusItem } from '../shared/mobile-status-slider.component';
import {
  mobileManualTaskRecommendedTarget,
  mobileManualTaskSelectedTarget,
  mobileManualTaskTargetEffect,
  mobileManualTaskTargetForSnapshot,
  mobileManualTaskTargetValid
} from '../shared/manual-payment-task-target';
import { manualPaymentAccountingRecipientLabel } from '../shared/manual-payment-recipient-summary';
import {
  MANUAL_PAYMENT_TASKS_UI,
  mobilePaymentRouteErrorCode,
  mobilePaymentRouteErrorMessage
} from '../shared/manual-payment-routing';
import { MobileManualCardPaymentFlowService } from '../shared/mobile-manual-card-payment-flow.service';
import { mobileManualCardPaymentIsCompleted } from '../shared/mobile-manual-card-payment';
import { MobileManualPaymentTaskOperationKeyDraft } from '../shared/manual-payment-operation-key';
import { manualPaymentTaskWorklist } from '../shared/manual-payment-task-visibility';
import { SpecialistPaymentReviewsComponent, type CoveredReviews } from './specialist-payment-reviews.component';
import { BankAttentionComponent, type BankAttentionActionEvent } from './bank-attention.component';
import type { BankAttention, SpecialistPaymentReview } from '../core/payment-administration.api';
import {
  canCloseManualPaymentAsUnpaid,
  canConfirmContractorPaymentSource,
  confirmedTotalKopecks,
  validReceiptEffectiveAt
} from '../shared/manual-payment-audit';
import { bankAttentionHeadline, pluralPayments, type BankAttentionGuards } from '../shared/bank-attention-actions';
import { paymentReceiptLine, type PaymentReceiptLine } from '../shared/payment-receipt-line';
import {
  paymentRowAmount,
  paymentRowFacts,
  paymentRowLabel,
  paymentRowRoute,
  paymentRowStatus,
  paymentRowTone,
  type PaymentRowTone
} from '../shared/payment-row';
import {
  bankMonthLabel,
  bankNowStats,
  bankRecipientPeriod,
  bankRecipientRole,
  bankTotalsScope,
  type BankNowStatFilter
} from '../shared/bank-totals';

/** The four sections of the page, as on the site: «Решить», «Платежи», «Итоги», «Настройки». */
type TbankMode = 'inbox' | 'payments' | 'totals' | 'settings';
type TbankSettingsMode = 'launch' | 'tasks' | 'profiles' | 'managers';
type PaymentStatusFilter = 'all' | 'active' | 'paid' | 'refunded' | 'failed' | 'created' | 'manual';
type Tone = 'blue' | 'green' | 'yellow' | 'red' | 'teal' | 'gray';

type StatusOption = {
  key: PaymentStatusFilter;
  label: string;
  icon: string;
  tone: Tone;
};

type ProfilePolicyDraft = {
  paymentPolicy: PaymentPolicy;
  manualPaymentType: ManualPaymentType;
  manualPhone: string;
  manualRecipientName: string;
  manualPaymentUrl: string;
  manualPaymentButtonLabel: string;
  manualComment: string;
  manualMonthlyLimitRubles: string;
};

const PAGE_SIZE = 10;
const DEFAULT_MANUAL_MONTHLY_LIMIT_RUBLES = 191000;
const DEFAULT_MANUAL_RECIPIENT_NAME = 'Сивохин И.И.';
const DEFAULT_MANUAL_PAYMENT_URL = 'https://pay.alfabank.ru/sc/EWwpfrArNZotkqOR';
const DEFAULT_MANUAL_PAYMENT_BUTTON_LABEL = 'Оплатить через Альфа-Банк';

function currentMonthInput(): string {
  const now = new Date();
  const month = String(now.getMonth() + 1).padStart(2, '0');
  return `${now.getFullYear()}-${month}`;
}

@Component({
  changeDetection: ChangeDetectionStrategy.Eager,
  selector: 'app-tbank-page',
  imports: [FormsModule, IonContent, IonModal, IonRefresher, IonRefresherContent, MobileBottomPagerComponent, MobileHeaderComponent, MobileRemindersComponent, MobileSearchBarComponent, MobileStatusSliderComponent, SpecialistPaymentReviewsComponent, BankAttentionComponent],
  template: `
    <div class="ion-page">
      <app-mobile-header title="Банк" />

      <ion-content fullscreen [scrollY]="false">
        <ion-refresher slot="fixed" [disabled]="refreshDisabled()" (ionRefresh)="refresh($event)">
          <ion-refresher-content />
        </ion-refresher>

        <app-mobile-reminders #reminders />

        <main class="tbank-page" (focusin)="setFormFieldFocused(true)" (focusout)="setFormFieldFocused(false)">
          <app-mobile-status-slider
            [items]="modeItems()"
            [activeKey]="mode()"
            ariaLabel="Разделы банка"
            (select)="selectModeItem($event)"
          />

          @if (mode() === 'payments') {
            <app-mobile-search-bar
              [value]="search()"
              placeholder="Компания, заказ, PaymentId, e-mail"
              [showRefresh]="false"
              [hasExtraAction]="true"
              (valueChange)="setSearch($event)"
              (searchSubmit)="submitSearch()"
            >
              <button
                mobileSearchActions
                class="date-filter-button"
                type="button"
                [class.active]="hasDateFilter()"
                (click)="openDateSheet()"
                [attr.aria-label]="'Период платежей: ' + dateFilterLabel()"
              >
                <span class="material-icons-sharp">date_range</span>
              </button>

              @if (hasFilters()) {
                <button mobileSearchActions type="button" (click)="resetFilters()" aria-label="Сбросить фильтры">
                  <span class="material-icons-sharp">close</span>
                </button>
              }

              <button mobileSearchActions type="button" (click)="load()" [disabled]="loading()" aria-label="Обновить">
                <span class="material-icons-sharp">refresh</span>
              </button>
            </app-mobile-search-bar>

          <app-mobile-status-slider
            [items]="paymentStatusItems()"
            [activeKey]="statusFilter()"
            ariaLabel="Статусы платежей"
            (select)="selectPaymentStatus($event)"
          />

          <app-mobile-status-slider
            [items]="paymentSourceItems()"
            [activeKey]="paymentSource()"
            ariaLabel="Источник платежей"
            (select)="selectPaymentSource($event)"
          />
          }

          @if (error() || journalError()) {
            <button class="inline-alert" type="button" (click)="load()">
              <span class="material-icons-sharp">error</span>
              <span>{{ error() || journalError() }}</span>
            </button>
          }

          @if (mode() === 'settings') {
            <app-mobile-status-slider
              [items]="settingsItems()"
              [activeKey]="settingsMode()"
              ariaLabel="Настройки банка"
              (select)="selectSettingsItem($event)"
            />
          }

          <!-- «Решить» stays in the page while another section is open: the journal reads its open checks. -->
          <section class="bank-inbox" [hidden]="mode() !== 'inbox'" aria-label="Решить">
            <app-bank-attention
              [guards]="attentionGuards"
              [busy]="mutatingId() !== null || reviews.busyId() !== null"
              (action)="onAttentionAction($event)"
              (loaded)="onAttentionLoaded($event)"
            />
            <app-specialist-payment-reviews
              #reviews
              [covered]="coveredReviews()"
              (reviewsChanged)="specialistOpenReviews.set($event)"
              (paymentChanged)="onSpecialistPaymentChanged()"
            />
          </section>

          @if (mode() === 'payments') {
            <section class="pay-rows" aria-label="Журнал платежей">
              @if (loading()) {
                <div class="empty-state">
                  <span class="material-icons-sharp">hourglass_top</span>
                  <strong>Загружаем платежи</strong>
                </div>
              } @else {
                @for (link of pageLinks(); track link.id) {
                  <button
                    type="button"
                    class="pay-row tone-{{ payRowTone(link) }}"
                    [attr.aria-label]="payRowLabel(link)"
                    (click)="openPayment(link)"
                  >
                    <span class="pay-row-top">
                      <strong class="pay-row-title">{{ paymentTitle(link) }}</strong>
                      <span class="pay-row-amount">{{ payRowAmount(link) }}</span>
                    </span>
                    <span class="pay-row-bottom">
                      <span class="pay-row-status tone-{{ payRowTone(link) }}">{{ payRowStatus(link) }}</span>
                      <span class="pay-row-facts">{{ payRowFacts(link) }}</span>
                    </span>
                  </button>
                } @empty {
                  <div class="empty-state">
                    <span class="material-icons-sharp">search_off</span>
                    <strong>{{ hasFilters() ? 'По фильтрам ничего не найдено' : 'Платежных ссылок пока нет' }}</strong>
                  </div>
                }
              }
            </section>

            <app-mobile-bottom-pager
              class="mobile-page-bottom-pager"
              [pageIndex]="pageIndex()"
              [totalPages]="totalPages()"
              (previous)="previousPage()"
              (next)="nextPage()"
            >
              <button mobilePagerActions class="reminder-hero-button" type="button" (click)="reminders.open()" aria-label="Напоминания">
                <span class="material-icons-sharp">notifications_active</span>
                @if (reminders.activeReminderCount()) {
                  <small>{{ reminders.activeReminderCount() }}</small>
                }
              </button>
              <button
                mobilePagerActions
                type="button"
                [class.active]="sortDirection() === 'asc'"
                (click)="toggleSort()"
                [attr.aria-label]="sortDirection() === 'asc' ? 'Показать сначала новые платежи' : 'Показать сначала старые платежи'"
              >
                <span class="material-icons-sharp">swap_vert</span>
              </button>
            </app-mobile-bottom-pager>
          } @else if (mode() === 'totals') {
            <section class="totals-list" aria-label="Итоги">
              <article class="totals-block">
                <header class="totals-head">
                  <div class="totals-heading">
                    <h2>Сейчас в платежах</h2>
                    <p>{{ totalsScope() }}. Нажмите на число, чтобы открыть эти платежи.</p>
                  </div>
                  @if (totalsNarrowed()) {
                    <button type="button" class="totals-button" (click)="resetFilters()">Без фильтров</button>
                  }
                </header>
                <div class="totals-stats">
                  @for (stat of nowStats(); track stat.key) {
                    <button
                      type="button"
                      class="totals-stat tone-{{ stat.tone }}"
                      [attr.aria-label]="stat.label + ': ' + stat.value + '. Открыть в платежах'"
                      (click)="openJournalWithStatus(stat.filter)"
                    >
                      <strong>{{ stat.value }}</strong>
                      <span>{{ stat.label }}</span>
                      @if (stat.note) {
                        <small>{{ stat.note }}</small>
                      }
                    </button>
                  } @empty {
                    <p class="totals-empty">
                      {{ journalLoading() || totalsLoading() ? 'Считаю…' : 'Цифры не прочитаны: потяните страницу вниз, чтобы обновить.' }}
                    </p>
                  }
                </div>
              </article>

              <article class="totals-block">
                <header class="totals-head">
                  <div class="totals-heading">
                    <h2>Переводы на карту за {{ recipientMonthLabel() }}</h2>
                    @if (recipientMonthlySummary(); as summary) {
                      <p>
                        Получателей: {{ summary.totalRecipients }} · {{ paymentsCount(summary.totalPayments) }} ·
                        {{ formatKopecks(summary.totalAmountKopecks) }} Суммы до возвратов.
                      </p>
                    } @else {
                      <p>Кому зачтены подтверждённые переводы. Суммы до возвратов.</p>
                    }
                  </div>
                </header>
                <div class="totals-month-row">
                  <label class="totals-month">
                    <span>Месяц</span>
                    <input
                      type="month"
                      [ngModel]="recipientSummaryMonth()"
                      (ngModelChange)="setRecipientSummaryMonth($event)"
                      aria-label="Месяц сводки по получателям"
                    >
                  </label>
                  <button type="button" class="totals-button" (click)="loadRecipientMonthlySummary()" [disabled]="loadingRecipientSummary()">
                    <span class="material-icons-sharp">refresh</span>
                    {{ loadingRecipientSummary() ? 'Обновляю' : 'Обновить' }}
                  </button>
                </div>

                @if (recipientSummaryError(); as summaryError) {
                  <p class="totals-error" role="alert">
                    {{ summaryError }} Платежи продолжают работать; повторите обновление сводки позже.
                  </p>
                }

                <ul class="totals-recipients">
                  @for (item of recipientSummaryItems(); track item.accountingRecipientKey || item.manualRecipientName) {
                    <li class="totals-recipient" [class.unknown]="item.attributionKnown === false">
                      <div class="totals-recipient-who">
                        <strong>{{ recipientSummaryRecipientLabel(item) }}</strong>
                        <small>{{ recipientRole(item) }}@if (recipientPeriod(item); as period) { · {{ period }} }</small>
                      </div>
                      <span class="totals-recipient-count">{{ paymentsCount(item.paymentCount) }}</span>
                      <strong class="totals-recipient-sum">{{ formatKopecks(item.amountKopecks) }}</strong>
                    </li>
                  } @empty {
                    <li class="totals-empty">
                      {{ loadingRecipientSummary() ? 'Загружаю…' : 'За этот месяц подтверждённых переводов на карту нет.' }}
                    </li>
                  }
                </ul>
                @if (recipientMonthlySummary(); as summary) {
                  @if (summary.items.length > 1) {
                    <footer class="totals-total">
                      <span>Итого</span>
                      <span class="totals-recipient-count">{{ paymentsCount(summary.totalPayments) }}</span>
                      <strong class="totals-recipient-sum">{{ formatKopecks(summary.totalAmountKopecks) }}</strong>
                    </footer>
                  }
                }
              </article>
            </section>
          } @else if (mode() === 'settings' && settingsMode() === 'launch') {
            <section class="launch-list" aria-label="Пульт запуска банка">
              @if (runtimeSettings(); as settings) {
                <article class="launch-card launch-summary-card">
                  <header>
                    <span class="material-icons-sharp">{{ settings.runtimeMode === 'TEST' ? 'science' : 'rocket_launch' }}</span>
                    <div>
                      <p>Пульт запуска</p>
                      <h2>{{ launchStateTitle() }}</h2>
                      <small>{{ launchStateDescription() }}</small>
                    </div>
                  </header>
                  @if (savingRuntimeSettings()) {
                    <span class="saving-note">Сохраняю настройки...</span>
                  }
                </article>

                <article class="launch-card">
                  <h3><span>1</span> Контур банка</h3>
                  <div class="segmented two">
                    <button type="button" [class.active]="settings.runtimeMode === 'TEST'" [disabled]="savingRuntimeSettings() || loading()" (click)="setRuntimeMode('TEST')">
                      <span class="material-icons-sharp">science</span>
                      Тестовый
                    </button>
                    <button type="button" [class.active]="settings.runtimeMode === 'LIVE'" [disabled]="savingRuntimeSettings() || loading()" (click)="setRuntimeMode('LIVE')">
                      <span class="material-icons-sharp">verified</span>
                      Боевой
                    </button>
                  </div>
                  <small>В тестовом контуре платежи не засчитываются как реальные.</small>
                </article>

                <article class="launch-card">
                  <h3><span>2</span> Что отправлять клиентам</h3>
                  <div class="segmented two">
                    <button type="button" [class.active]="settings.paymentInstructionSource === 'MANAGER_TEXT'" [disabled]="savingRuntimeSettings() || loading()" (click)="setPaymentInstructionSource('MANAGER_TEXT')">
                      <span class="material-icons-sharp">article</span>
                      Альфа / текст
                    </button>
                    <button type="button" [class.active]="usesBankPaymentInstructionSource(settings.paymentInstructionSource)" [disabled]="savingRuntimeSettings() || loading() || settings.runtimeMode === 'TEST'" (click)="setPaymentInstructionSource('BANK_LINK')">
                      <span class="material-icons-sharp">link</span>
                      Банковские ссылки
                    </button>
                  </div>
                  <small>Переключает автоответчик и счета после плохого отзыва.</small>
                </article>

                <article class="launch-card">
                  <h3><span>3</span> После подтверждения оплаты</h3>
                  <div class="segmented two">
                    <button type="button" [class.active]="!settings.applyConfirmedPayments" [disabled]="savingRuntimeSettings() || loading()" (click)="setApplyConfirmedPayments(false)">
                      <span class="material-icons-sharp">fact_check</span>
                      Только журнал
                    </button>
                    <button type="button" [class.active]="settings.applyConfirmedPayments" [disabled]="savingRuntimeSettings() || loading() || settings.runtimeMode === 'TEST'" (click)="setApplyConfirmedPayments(true)">
                      <span class="material-icons-sharp">paid</span>
                      Оплачивать заказ
                    </button>
                  </div>
                  <small>Полное включение переводит заказ в оплату по webhook CONFIRMED.</small>
                </article>

                <article class="launch-card">
                  <h3><span>4</span> Способы на /pay</h3>
                  <div class="segmented four">
                    <button type="button" [class.active]="settings.paymentPageMode === 'SBP_PRIMARY'" [disabled]="savingRuntimeSettings() || loading()" (click)="setPaymentPageMode('SBP_PRIMARY')">
                      <span class="material-icons-sharp">account_balance_wallet</span>
                      СБП + карта
                    </button>
                    <button type="button" [class.active]="settings.paymentPageMode === 'BANK_PRIMARY'" [disabled]="savingRuntimeSettings() || loading()" (click)="setPaymentPageMode('BANK_PRIMARY')">
                      <span class="material-icons-sharp">credit_card</span>
                      Карта + СБП
                    </button>
                    <button type="button" [class.active]="settings.paymentPageMode === 'SBP_ONLY'" [disabled]="savingRuntimeSettings() || loading()" (click)="setPaymentPageMode('SBP_ONLY')">
                      <span class="material-icons-sharp">mobile_friendly</span>
                      Только СБП
                    </button>
                    <button type="button" [class.active]="settings.paymentPageMode === 'BANK_ONLY'" [disabled]="savingRuntimeSettings() || loading()" (click)="setPaymentPageMode('BANK_ONLY')">
                      <span class="material-icons-sharp">payments</span>
                      Только банк
                    </button>
                  </div>
                  <small>{{ paymentPageModeDescription() }}</small>
                </article>

                <article class="launch-card">
                  <h3><span>5</span> Быстрые методы банка</h3>
                  <label class="toggle-row">
                    <span><strong>T-Pay</strong><small>Показывать в банковском блоке</small></span>
                    <input type="checkbox" [checked]="settings.tpayEnabled" [disabled]="savingRuntimeSettings() || loading()" (change)="setFastBankMethodSwitch('tpayEnabled', $any($event.target).checked)">
                  </label>
                  <label class="toggle-row">
                    <span><strong>SberPay</strong><small>Показывать в банковском блоке</small></span>
                    <input type="checkbox" [checked]="settings.sberpayEnabled" [disabled]="savingRuntimeSettings() || loading()" (change)="setFastBankMethodSwitch('sberpayEnabled', $any($event.target).checked)">
                  </label>
                  <label class="toggle-row">
                    <span><strong>Mir Pay</strong><small>Показывать в банковском блоке</small></span>
                    <input type="checkbox" [checked]="settings.mirpayEnabled" [disabled]="savingRuntimeSettings() || loading()" (change)="setFastBankMethodSwitch('mirpayEnabled', $any($event.target).checked)">
                  </label>
                  <small>{{ fastBankMethodDescription() }}</small>
                </article>

                <article class="launch-card">
                  <h3><span>6</span> Базовые переключатели</h3>
                  <label class="toggle-row">
                    <span><strong>API</strong><small>Разрешить работу банковского backend</small></span>
                    <input type="checkbox" [checked]="settings.tbankEnabled" [disabled]="savingRuntimeSettings() || loading()" (change)="setCoreSwitch('tbankEnabled', $any($event.target).checked)">
                  </label>
                  <label class="toggle-row">
                    <span><strong>Ссылки</strong><small>Создание платежных ссылок</small></span>
                    <input type="checkbox" [checked]="settings.paymentLinksEnabled" [disabled]="savingRuntimeSettings() || loading()" (change)="setCoreSwitch('paymentLinksEnabled', $any($event.target).checked)">
                  </label>
                  <label class="toggle-row">
                    <span><strong>UI менеджера</strong><small>Показывать платежный UI менеджерам</small></span>
                    <input type="checkbox" [checked]="settings.managerUiEnabled" [disabled]="savingRuntimeSettings() || loading()" (change)="setCoreSwitch('managerUiEnabled', $any($event.target).checked)">
                  </label>
                </article>
              } @else {
                <div class="empty-state">
                  <span class="material-icons-sharp">hourglass_top</span>
                  <strong>Настройки запуска загружаются</strong>
                </div>
              }
            </section>
          } @else if (mode() === 'settings' && settingsMode() === 'tasks') {
            <section class="task-list" aria-label="Ручные платежные задания">
              <article class="manager-save-card">
                <div>
                  <p>Ручные платежи</p>
                  <h2>Задания менеджерам</h2>
                </div>
                <button type="button" (click)="load()" [disabled]="loading()">
                  <span class="material-icons-sharp">refresh</span>
                  Обновить
                </button>
              </article>

              <article class="profile-card manual-task-form">
                <header>
                  <span class="material-icons-sharp">playlist_add</span>
                  <div>
                    <h2>Создать задание</h2>
                    <small>Приоритетнее лимита профиля и не уменьшает месячный счетчик.</small>
                  </div>
                </header>

                <label class="profile-field">
                  <span>Менеджер</span>
                  <select [ngModel]="adminTaskManagerId()" (ngModelChange)="setAdminTaskManagerId($event)">
                    <option [ngValue]="null">Выберите менеджера</option>
                    @for (manager of managerProfiles(); track manager.managerId) {
                      <option [ngValue]="manager.managerId">
                        {{ manager.managerTitle }} · {{ manager.paymentProfileName || 'по умолчанию' }}
                      </option>
                    }
                  </select>
                </label>

                <div class="segmented two profile-policy-segment">
                  <button
                    type="button"
                    [class.active]="adminTaskPaymentType() === 'MOBILE_BANK'"
                    (click)="setAdminTaskPaymentType('MOBILE_BANK')"
                  >
                    <span class="material-icons-sharp">phone_iphone</span>
                    Телефон
                  </button>
                  <button
                    type="button"
                    [class.active]="adminTaskPaymentType() === 'EXTERNAL_LINK'"
                    (click)="setAdminTaskPaymentType('EXTERNAL_LINK')"
                  >
                    <span class="material-icons-sharp">link</span>
                    Ссылка Альфа
                  </button>
                </div>

                @if (adminTaskPaymentType() === 'EXTERNAL_LINK') {
                  <label class="profile-field">
                    <span>Ссылка оплаты</span>
                    <input
                      type="url"
                      [ngModel]="adminTaskPaymentUrl()"
                      (ngModelChange)="setAdminTaskPaymentUrl($event)"
                      placeholder="https://pay.alfabank.ru/..."
                    >
                  </label>
                  <label class="profile-field">
                    <span>Текст кнопки</span>
                    <input
                      type="text"
                      [ngModel]="adminTaskPaymentButtonLabel()"
                      (ngModelChange)="setAdminTaskPaymentButtonLabel($event)"
                      placeholder="Оплатить через Альфа-Банк"
                    >
                  </label>
                } @else {
                  <label class="profile-field">
                    <span>Телефон</span>
                    <input
                      type="tel"
                      [ngModel]="adminTaskPhone()"
                      (ngModelChange)="setAdminTaskPhone($event)"
                      placeholder="+7..."
                    >
                  </label>
                }

                <label class="profile-field">
                  <span>Получатель в банке</span>
                  <input
                    type="text"
                    [ngModel]="adminTaskRecipient()"
                    (ngModelChange)="setAdminTaskRecipient($event)"
                    placeholder="ФИО получателя"
                  >
                </label>

                <div class="amount-row">
                  <label class="profile-field">
                    <span>Сумма, руб.</span>
                    <input
                      type="number"
                      min="1"
                      step="1"
                      inputmode="numeric"
                      [ngModel]="adminTaskAmountRubles()"
                      (ngModelChange)="setAdminTaskAmountRubles($event)"
                      placeholder="50000"
                    >
                  </label>
                  <label class="profile-field">
                    <span>Комментарий</span>
                    <input
                      type="text"
                      [ngModel]="adminTaskComment()"
                      (ngModelChange)="setAdminTaskComment($event)"
                      placeholder="Необязательно"
                    >
                  </label>
                </div>
                <label class="profile-field manual-task-accounting-field">
                  <span>Кому учитывать оплату</span>
                  <select [ngModel]="adminTaskAccountingTargetKey()" (ngModelChange)="setAdminTaskAccountingTarget($event)" [disabled]="adminTaskAccountingTargetsLoading() || adminTaskManagerId() == null || !adminTaskAmountRubles()">
                    <option value="">Выберите получателя</option>
                    @for (target of adminTaskAccountingTargets(); track target.key) {
                      <option [value]="target.key" [disabled]="!target.enabled || target.kind === 'UNRESOLVED'">{{ target.label }}</option>
                    }
                  </select>
                </label>
                @if (adminTaskAccountingTargetsLoading()) {
                  <small class="manual-task-accounting-note">Проверяем лимиты и резервы…</small>
                } @else if (adminTaskAccountingTargetError()) {
                  <small class="manual-task-accounting-warning" role="alert">{{ adminTaskAccountingTargetError() }}</small>
                } @else if (selectedAdminTaskAccountingTarget(); as target) {
                  <div class="manual-task-accounting-preview">
                    <strong>{{ target.label }}</strong>
                    <small>{{ manualTaskTargetEffect(target) }}</small>
                    @if (target.currentAvailableKopecks != null) {
                      <small>Доступно сейчас: {{ formatKopecks(target.currentAvailableKopecks) }}</small>
                    }
                    @if ((target.projectedOverrunKopecks || 0) > 0) {
                      <small class="manual-task-accounting-warning">Превышение {{ formatKopecks(target.projectedOverrunKopecks) }} будет сохранено как аномалия; сумма не уменьшится и не уйдёт владельцу.</small>
                      <label class="manual-task-accounting-ack">
                        <input type="checkbox" [ngModel]="adminTaskAccountingTargetAcknowledged()" (ngModelChange)="setAdminTaskAccountingTargetAcknowledged($event)">
                        <span>Подтверждаю создание задания с превышением.</span>
                      </label>
                    }
                  </div>
                }

                <footer class="task-actions">
                  <button type="button" class="confirm" (click)="createManualTask()" [disabled]="!canCreateManualTask()">
                    <span class="material-icons-sharp">{{ savingManualTask() ? 'hourglass_top' : 'add' }}</span>
                    {{ savingManualTask() ? 'создаю' : 'создать' }}
                  </button>
                  <button type="button" (click)="resetAdminTaskDraft()" [disabled]="savingManualTask()">
                    новый черновик
                  </button>
                </footer>
              </article>

              @for (task of visibleManualTasks(); track task.id) {
                <article class="profile-card manual-task-card" [class.disabled]="task.status !== 'ACTIVE'">
                  <header>
                    <span class="material-icons-sharp">playlist_add_check</span>
                    <div>
                      <h2>{{ manualTaskTitle(task) }}</h2>
                      <small>{{ manualTaskTargetLine(task) }}</small>
                      <small>Учёт: {{ task.accountingTargetResolved === false ? 'получатель не привязан' : (task.accountingTargetLabel || 'не указан') }}</small>
                    </div>
                    <span class="status-pill {{ task.status === 'ACTIVE' ? 'manual' : 'neutral' }}">
                      {{ manualTaskStatusLabel(task.status) }}
                    </span>
                  </header>

                  <div class="manual-limit-box">
                    <div>
                      <strong>{{ formatKopecks(task.reservedAmountKopecks) }}</strong>
                      <small>
                        из {{ formatKopecks(task.targetAmountKopecks) }}
                        · подтверждено {{ formatKopecks(task.confirmedAmountKopecks) }}
                        · ждут {{ task.pendingCount }}
                      </small>
                    </div>
                    <div class="limit-bar">
                      <span [style.width.%]="manualTaskProgressPercent(task)"></span>
                    </div>
                  </div>

                  <div class="meta-grid">
                    <span>
                      <small>Профиль</small>
                      <strong>{{ task.paymentProfileName || 'по умолчанию' }}</strong>
                    </span>
                    <span>
                      <small>Менеджер</small>
                      <strong>{{ task.managerTitle || task.username }}</strong>
                    </span>
                  </div>

                  @if (task.comment) {
                    <div class="manual-note">
                      <strong>Комментарий</strong>
                      <small>{{ task.comment }}</small>
                    </div>
                  }

                  @if (task.accountingTargetResolved === false) {
                    <div class="manual-note manual-task-accounting-warning">
                      <strong>Нужна привязка получателя</strong>
                      <small>Новые счета и подтверждение оплаты заблокированы, пока вы явно не выберете учёт.</small>
                    </div>
                  }
                  @if ((task.targetProjectedOverrunKopecks || 0) > 0) {
                    <div class="manual-note manual-task-accounting-warning">
                      <strong>Нужна сверка</strong>
                      <small>Учёт получателя превышает доступный лимит на {{ formatKopecks(task.targetProjectedOverrunKopecks) }}.</small>
                    </div>
                  }

                  @if (editingTaskId() === task.id) {
                    <div class="manual-task-edit-card">
                      <div class="segmented two profile-policy-segment">
                        <button type="button" [class.active]="editTaskPaymentType() === 'MOBILE_BANK'" (click)="setEditTaskPaymentType('MOBILE_BANK')">Телефон</button>
                        <button type="button" [class.active]="editTaskPaymentType() === 'EXTERNAL_LINK'" (click)="setEditTaskPaymentType('EXTERNAL_LINK')">Ссылка</button>
                      </div>
                      @if (editTaskPaymentType() === 'EXTERNAL_LINK') {
                        <label class="profile-field"><span>Ссылка оплаты</span><input type="url" [ngModel]="editTaskPaymentUrl()" (ngModelChange)="editTaskPaymentUrl.set($event || '')"></label>
                        <label class="profile-field"><span>Текст кнопки</span><input [ngModel]="editTaskPaymentButtonLabel()" (ngModelChange)="editTaskPaymentButtonLabel.set($event || '')"></label>
                      } @else {
                        <label class="profile-field"><span>Телефон</span><input type="tel" [ngModel]="editTaskPhone()" (ngModelChange)="editTaskPhone.set($event || '')"></label>
                      }
                      <label class="profile-field"><span>Получатель в банке</span><input [ngModel]="editTaskRecipient()" (ngModelChange)="editTaskRecipient.set($event || '')"></label>
                      <label class="profile-field"><span>Цель, руб.</span><input type="number" min="1" [ngModel]="editTaskAmountRubles()" (ngModelChange)="setEditTaskAmountRubles($event)"></label>
                      <label class="profile-field"><span>Комментарий</span><input [ngModel]="editTaskComment()" (ngModelChange)="editTaskComment.set($event || '')"></label>
                      <label class="profile-field">
                        <span>Кому учитывать оплату</span>
                        <select [ngModel]="editTaskAccountingTargetKey()" (ngModelChange)="setEditTaskAccountingTarget($event)" [disabled]="editTaskAccountingTargetsLoading()">
                          <option value="">Выберите получателя</option>
                          @for (target of editTaskAccountingTargets(); track target.key) {
                            <option [value]="target.key" [disabled]="!target.enabled || target.kind === 'UNRESOLVED'">{{ target.label }}</option>
                          }
                        </select>
                      </label>
                      @if (editTaskAccountingTargetsLoading()) {
                        <small class="manual-task-accounting-note">Пересчитываем лимит…</small>
                      } @else if (editTaskAccountingTargetError()) {
                        <small class="manual-task-accounting-warning" role="alert">{{ editTaskAccountingTargetError() }}</small>
                      } @else if (selectedEditTaskAccountingTarget(); as target) {
                        <div class="manual-task-accounting-preview">
                          <strong>{{ target.label }}</strong>
                          <small>{{ manualTaskTargetEffect(target) }}</small>
                          @if ((target.projectedOverrunKopecks || 0) > 0) {
                            <small class="manual-task-accounting-warning">Превышение {{ formatKopecks(target.projectedOverrunKopecks) }} будет сохранено как аномалия.</small>
                            <label class="manual-task-accounting-ack">
                              <input type="checkbox" [ngModel]="editTaskAccountingTargetAcknowledged()" (ngModelChange)="setEditTaskAccountingTargetAcknowledged($event)">
                              <span>Подтверждаю сохранение с превышением.</span>
                            </label>
                          }
                        </div>
                      }
                    </div>
                  }

                  <footer class="task-actions">
                    @if (editingTaskId() === task.id) {
                      <button type="button" class="confirm" (click)="saveManualTaskEdit(task)" [disabled]="!canSaveManualTaskEdit(task)"><span class="material-icons-sharp">save</span>сохранить</button>
                      <button type="button" (click)="cancelManualTaskEdit()" [disabled]="mutatingTaskId() === task.id"><span class="material-icons-sharp">close</span>закрыть</button>
                    } @else {
                    @if (task.status !== 'COMPLETED' && task.status !== 'CANCELED') {
                      <button type="button" (click)="startManualTaskEdit(task)" [disabled]="mutatingTaskId() === task.id"><span class="material-icons-sharp">edit</span>ред.</button>
                    }
                    @if (task.status === 'ACTIVE') {
                      <button type="button" (click)="updateManualTaskStatus(task, 'PAUSED')" [disabled]="mutatingTaskId() === task.id">
                        <span class="material-icons-sharp">pause</span>
                        пауза
                      </button>
                    } @else if (task.status === 'PAUSED') {
                      <button type="button" class="confirm" (click)="updateManualTaskStatus(task, 'ACTIVE')" [disabled]="mutatingTaskId() === task.id">
                        <span class="material-icons-sharp">play_arrow</span>
                        включить
                      </button>
                    }
                    @if (task.status !== 'COMPLETED' && task.status !== 'CANCELED') {
                      <button type="button" class="refund" (click)="updateManualTaskStatus(task, 'CANCELED')" [disabled]="mutatingTaskId() === task.id">
                        <span class="material-icons-sharp">close</span>
                        отменить
                      </button>
                    }
                    }
                  </footer>
                </article>
              } @empty {
                <div class="empty-state">
                  <span class="material-icons-sharp">playlist_add</span>
                  <strong>Ручных заданий пока нет</strong>
                </div>
              }
            </section>
          } @else if (mode() === 'settings' && settingsMode() === 'profiles') {
            <section class="profile-list" aria-label="Платежные профили">
              @if (status(); as bank) {
                <article class="bank-card">
                  <span class="material-icons-sharp">{{ bank.enabled ? 'verified' : 'power_settings_new' }}</span>
                  <div>
                    <p>Банк</p>
                    <h2>{{ bank.enabled ? 'API включен' : 'API выключен' }}</h2>
                    <small>
                      {{ bank.testMode ? 'тестовый терминал' : 'боевой терминал' }} ·
                      {{ bank.applyConfirmedPayments ? 'заказы переводятся автоматически' : 'ручной перевод заказов' }}
                    </small>
                  </div>
                  <button type="button" class="icon-button" (click)="load()" [disabled]="loading()" aria-label="Обновить">
                    <span class="material-icons-sharp">refresh</span>
                  </button>
                </article>
              }

              <article class="manager-save-card">
                <div>
                  <p>Маршрутизация оплат</p>
                  <h2>Профили, лимиты и телефон</h2>
                </div>
                <button type="button" (click)="saveProfilePolicies()" [disabled]="savingProfilePolicies() || loading()">
                  <span class="material-icons-sharp">save</span>
                  {{ savingProfilePolicies() ? 'Сохраняю' : 'Сохранить' }}
                </button>
              </article>

              @for (profile of profiles(); track profile.id) {
                <article class="profile-card" [class.disabled]="!profile.enabled">
                  <header>
                    <span class="material-icons-sharp">storefront</span>
                    <div>
                      <h2>{{ profile.name }}</h2>
                      <small>{{ profile.defaultProfile ? 'По умолчанию' : 'Дополнительный' }} · {{ profilePolicyLabel(profile) }}</small>
                    </div>
                    <span class="status-pill {{ profile.hasPassword ? 'paid' : 'failed' }}">
                      {{ profile.hasPassword ? 'секрет есть' : 'нет секрета' }}
                    </span>
                  </header>
                  <div class="meta-grid">
                    <span>
                      <small>Терминал</small>
                      <strong>{{ profile.terminalKey }}</strong>
                    </span>
                    <span>
                      <small>Режим</small>
                      <strong>{{ profile.testMode ? 'тест' : 'боевой' }}</strong>
                    </span>
                    <span>
                      <small>Провайдер</small>
                      <strong>{{ paymentProviderLabel(profile.provider) }}</strong>
                    </span>
                    <span>
                      <small>Статус</small>
                      <strong>{{ profile.enabled ? 'включен' : 'выключен' }}</strong>
                    </span>
                  </div>

                  <div class="manual-limit-box">
                    <div>
                      <strong>{{ formatKopecks(profile.manualMonthlyUsedKopecks) }}</strong>
                      <small>из {{ formatKopecks(profileManualLimitKopecks(profile)) }} · ожидают {{ profile.manualMonthlyPendingCount }}</small>
                    </div>
                    <div class="limit-bar">
                      <span [style.width.%]="profileManualUsagePercent(profile)"></span>
                    </div>
                  </div>

                  <div class="segmented two profile-policy-segment">
                    <button
                      type="button"
                      [class.active]="profilePolicy(profile.id).paymentPolicy === 'T_BANK_ONLY'"
                      (click)="setProfilePolicy(profile.id, 'T_BANK_ONLY')"
                    >
                      <span class="material-icons-sharp">account_balance</span>
                      Только банк
                    </button>
                    <button
                      type="button"
                      [class.active]="profilePolicy(profile.id).paymentPolicy === 'MANUAL_UNTIL_LIMIT_THEN_TBANK'"
                      (click)="setProfilePolicy(profile.id, 'MANUAL_UNTIL_LIMIT_THEN_TBANK')"
                    >
                      <span class="material-icons-sharp">phone_iphone</span>
                      Телефон до лимита
                    </button>
                  </div>

                  <label class="profile-field">
                    <span>Месячный лимит ручных оплат, руб.</span>
                    <input
                      type="number"
                      min="0"
                      step="1000"
                      [ngModel]="profilePolicy(profile.id).manualMonthlyLimitRubles"
                      (ngModelChange)="setProfileManualLimit(profile.id, $event)"
                    >
                  </label>

                  @if (profilePolicy(profile.id).paymentPolicy === 'MANUAL_UNTIL_LIMIT_THEN_TBANK') {
                    <div class="segmented two profile-policy-segment">
                      <button
                        type="button"
                        [class.active]="profilePolicy(profile.id).manualPaymentType === 'MOBILE_BANK'"
                        (click)="setProfileManualPaymentType(profile.id, 'MOBILE_BANK')"
                      >
                        <span class="material-icons-sharp">phone_iphone</span>
                        Телефон
                      </button>
                      <button
                        type="button"
                        [class.active]="profilePolicy(profile.id).manualPaymentType === 'EXTERNAL_LINK'"
                        (click)="setProfileManualPaymentType(profile.id, 'EXTERNAL_LINK')"
                      >
                        <span class="material-icons-sharp">link</span>
                        Ссылка Альфа
                      </button>
                    </div>

                    @if (profilePolicy(profile.id).manualPaymentType === 'EXTERNAL_LINK') {
                      <label class="profile-field">
                        <span>Ссылка оплаты</span>
                        <input
                          type="url"
                          [ngModel]="profilePolicy(profile.id).manualPaymentUrl"
                          (ngModelChange)="setProfileManualPaymentUrl(profile.id, $event)"
                          placeholder="https://pay.alfabank.ru/..."
                        >
                      </label>
                      <label class="profile-field">
                        <span>Текст кнопки</span>
                        <input
                          type="text"
                          [ngModel]="profilePolicy(profile.id).manualPaymentButtonLabel"
                          (ngModelChange)="setProfileManualPaymentButtonLabel(profile.id, $event)"
                          placeholder="Оплатить через Альфа-Банк"
                        >
                      </label>
                    } @else {
                      <label class="profile-field">
                        <span>Телефон для перевода</span>
                        <input
                          type="text"
                          [ngModel]="profilePolicy(profile.id).manualPhone"
                          (ngModelChange)="setProfileManualPhone(profile.id, $event)"
                          placeholder="+7..."
                        >
                      </label>
                    }

                    <label class="profile-field">
                      <span>Получатель</span>
                      <input
                        type="text"
                        [ngModel]="profilePolicy(profile.id).manualRecipientName"
                        (ngModelChange)="setProfileManualRecipient(profile.id, $event)"
                        placeholder="Имя в банке"
                      >
                    </label>
                    <label class="profile-field">
                      <span>Комментарий</span>
                      <input
                        type="text"
                        [ngModel]="profilePolicy(profile.id).manualComment"
                        (ngModelChange)="setProfileManualComment(profile.id, $event)"
                        placeholder="Оплата заказа №{orderId}"
                      >
                    </label>
                  }
                </article>
              } @empty {
                <div class="empty-state">Профили не найдены.</div>
              }
            </section>
          } @else if (mode() === 'settings' && settingsMode() === 'managers') {
            <section class="manager-profile-list" aria-label="Платежные профили менеджеров">
              <article class="manager-save-card">
                <div>
                  <p>Маршрутизация оплат</p>
                  <h2>Профили и менеджеры</h2>
                </div>
                <button type="button" (click)="saveRoutingSettings()" [disabled]="savingRoutingSettings() || loading()">
                  <span class="material-icons-sharp">save</span>
                  {{ savingRoutingSettings() ? 'Сохраняю' : 'Сохранить' }}
                </button>
              </article>

              @for (manager of managerProfiles(); track manager.managerId) {
                <label class="manager-row">
                  <span>
                    <strong>{{ manager.managerTitle }}</strong>
                    <small>ID {{ manager.managerId }} · {{ manager.username || 'без логина' }}</small>
                  </span>
                  <select
                    [ngModel]="selectedProfileId(manager)"
                    (ngModelChange)="setManagerProfile(manager.managerId, $event)"
                    [attr.aria-label]="'Профиль для ' + manager.managerTitle"
                  >
                    <option [ngValue]="null">По умолчанию</option>
                    @for (profile of profiles(); track profile.id) {
                      <option [ngValue]="profile.id">{{ profile.name }}</option>
                    }
                  </select>
                </label>
              } @empty {
                <div class="empty-state">Менеджеры не найдены.</div>
              }
            </section>
          }
        </main>

        <ion-modal class="sheet-modal tbank-payment-sheet" [isOpen]="selectedPayment() !== null" (didDismiss)="closePayment()">
          <ng-template>
            @if (selectedPayment(); as link) {
              <div class="sheet-body tbank-payment-sheet-body">
                <header class="sheet-head">
                  <div>
                    <p class="sheet-note">Заказ №{{ link.orderId || '—' }} · счёт №{{ link.id }}</p>
                    <h2>{{ paymentTitle(link) }}</h2>
                  </div>
                  <button class="icon-button" type="button" (click)="closePayment()" aria-label="Закрыть карточку платежа">
                    <span class="material-icons-sharp">close</span>
                  </button>
                </header>

                <section class="sheet-form-content tbank-payment-sheet-content">
                  <article class="payment-card tone-{{ rowTone(link) }}">
                    <div class="pay-card-sum">
                      <strong>{{ payRowAmount(link) }}</strong>
                      <span class="pay-row-status tone-{{ payRowTone(link) }}">{{ payRowStatus(link) }}</span>
                    </div>
                    <p class="pay-card-route">{{ payRowRoute(link) }}</p>

                    @if (paymentAddress(link) || paymentCategory(link)) {
                      <div class="payment-context-row">
                        @if (paymentAddress(link)) {
                          <span>
                            <small>Адрес</small>
                            <strong>{{ paymentAddress(link) }}</strong>
                          </span>
                        }
                        @if (paymentCategory(link)) {
                          <span>
                            <small>Категория</small>
                            <strong>{{ paymentCategory(link) }}</strong>
                          </span>
                        }
                      </div>
                    }

                    @if (isManualPayment(link)) {
                      @if (isExternalManualPayment(link)) {
                        <button
                          type="button"
                          class="copy-line manual"
                          (click)="openUrl(link.manualPaymentUrl)"
                          [disabled]="!link.manualPaymentUrl"
                        >
                          <span class="material-icons-sharp">open_in_new</span>
                          {{ link.manualPaymentButtonLabel || 'Ссылка Альфа-Банк' }}
                        </button>
                      } @else {
                        <button
                          type="button"
                          class="copy-line manual"
                          (click)="copy(link.manualPhone, 'manual-phone-' + link.id)"
                          [disabled]="!link.manualPhone"
                        >
                          <span class="material-icons-sharp">{{ copied() === 'manual-phone-' + link.id ? 'check' : 'content_copy' }}</span>
                          {{ link.manualPhone || 'Телефон не указан' }}
                        </button>
                      }
                      <div class="manual-note">
                        <strong>{{ manualRecipientDisplay(link) }}</strong>
                        <small>{{ manualSourceLabel(link) }} · {{ link.manualComment || 'Комментарий не задан' }}</small>
                      </div>
                    } @else {
                      <button
                        type="button"
                        class="copy-line"
                        (click)="copy(link.tbankPaymentId, 'payment-' + link.id)"
                        [disabled]="!link.tbankPaymentId"
                      >
                        <span class="material-icons-sharp">{{ copied() === 'payment-' + link.id ? 'check' : 'content_copy' }}</span>
                        {{ link.tbankPaymentId || 'PaymentId не получен' }}
                      </button>
                    }

                    <div class="meta-grid">
                      <span>
                        <small>{{ isManualPayment(link) ? 'Метод' : 'OrderId' }}</small>
                        <strong>{{ isManualPayment(link) ? paymentMethodLabel(link) : (link.tbankOrderId || '-') }}</strong>
                      </span>
                      <span>
                        <small>Профиль</small>
                        <strong>{{ link.paymentProfileName || link.tbankTerminalKey || 'Основной' }}</strong>
                      </span>
                      <span>
                        <small>Создан</small>
                        <strong>{{ shortDate(link.createdAt) }}</strong>
                      </span>
                      <span>
                        <small>Истекает</small>
                        <strong>{{ shortDate(link.expiresAt) }}</strong>
                      </span>
                      @if (isManualPayment(link)) {
                        @if ((link.confirmedAmountKopecks ?? 0) > 0) {
                          <span>
                            <small>Подтверждено по выписке</small>
                            <strong>{{ formatKopecks(link.confirmedAmountKopecks) }}</strong>
                          </span>
                        }
                        <span>
                          <small>Сверка</small>
                          <strong>{{ shortDate(link.manualConfirmedAt || link.manualReportedAt) }}</strong>
                        </span>
                      }
                    </div>

                    @if (receiptLine(link); as receipt) {
                      <p class="receipt-line" [class.receipt-quiet]="receipt.tone === 'quiet'">
                        <span class="material-icons-sharp" aria-hidden="true">{{ receipt.icon }}</span>
                        <span>{{ receipt.text }}</span>
                      </p>
                    }

                    @if (link.payerEmail) {
                      <button type="button" class="copy-line email" (click)="copy(link.payerEmail, 'email-' + link.id)">
                        <span class="material-icons-sharp">{{ copied() === 'email-' + link.id ? 'check' : 'mail' }}</span>
                        {{ link.payerEmail }}
                      </button>
                    }

                    @if (link.lastError) {
                      <p class="error-text">
                        <span class="material-icons-sharp">priority_high</span>
                        {{ link.lastError }}
                      </p>
                    }

                    <footer>
                      <button type="button" (click)="openUrl(link.publicUrl)" [disabled]="!link.publicUrl">
                        <span class="material-icons-sharp">open_in_new</span>
                        ссылка
                      </button>
                      @if (canConfirmManual(link)) {
                        <button type="button" class="confirm" (click)="confirmManual(link)" [disabled]="mutatingId() === link.id">
                          <span class="material-icons-sharp">done_all</span>
                          {{ mutatingId() === link.id ? '...' : 'подтвердить' }}
                        </button>
                      }
                      @if (canConfirmContractorSource(link)) {
                        <button type="button" class="confirm" (click)="openContractorAudit(link)" [disabled]="mutatingId() === link.id">
                          <span class="material-icons-sharp">fact_check</span>
                          сверить поступление
                        </button>
                      }
                      @if (canCloseManualAsUnpaid(link)) {
                        <button type="button" class="refund" (click)="openUnpaidAudit(link)" [disabled]="mutatingId() === link.id">
                          <span class="material-icons-sharp">money_off</span>
                          платежа нет
                        </button>
                      }
                      @if (!isManualPayment(link)) {
                        <button type="button" (click)="openUrl(link.paymentUrl)" [disabled]="!link.paymentUrl">
                          <span class="material-icons-sharp">credit_card</span>
                          банк
                        </button>
                        <button
                          type="button"
                          class="refund"
                          (click)="cancel(link)"
                          [disabled]="!link.refundable || mutatingId() === link.id"
                        >
                          <span class="material-icons-sharp">undo</span>
                          {{ mutatingId() === link.id ? '...' : 'возврат' }}
                        </button>
                      }
                    </footer>
                  </article>
                </section>
              </div>
            }
          </ng-template>
        </ion-modal>

        <ion-modal class="sheet-modal tbank-date-sheet" [isOpen]="dateSheetOpen()" (didDismiss)="closeDateSheet()">
          <ng-template>
            <form class="sheet-body tbank-date-sheet-body" (ngSubmit)="applyDateSheet()">
              <header class="sheet-head">
                <div>
                  <p class="sheet-note">Банк</p>
                  <h2>Период платежей</h2>
                </div>
                <button class="icon-button" type="button" (click)="closeDateSheet()" aria-label="Закрыть">
                  <span class="material-icons-sharp">close</span>
                </button>
              </header>

              <section class="sheet-form-content tbank-date-form">
                <label class="sheet-field">
                  <span>С</span>
                  <input
                    name="tbankDateFrom"
                    type="date"
                    [ngModel]="draftDateFrom()"
                    (ngModelChange)="setDraftDateFrom($event)"
                  >
                </label>

                <label class="sheet-field">
                  <span>По</span>
                  <input
                    name="tbankDateTo"
                    type="date"
                    [ngModel]="draftDateTo()"
                    (ngModelChange)="setDraftDateTo($event)"
                  >
                </label>
              </section>

              <div class="sheet-actions tbank-date-actions">
                <button class="secondary" type="button" (click)="clearDateSheet()">Сбросить</button>
                <button class="secondary" type="button" (click)="closeDateSheet()">Отмена</button>
                <button type="submit">Применить</button>
              </div>
            </form>
          </ng-template>
        </ion-modal>

        <ion-modal class="sheet-modal tbank-audit-sheet" [isOpen]="paymentAuditLink() !== null" [canDismiss]="mutatingId() !== paymentAuditLink()?.id" (didDismiss)="closePaymentAudit()">
          <ng-template>
            @if (paymentAuditLink(); as link) {
              <form class="sheet-body tbank-audit-sheet-body" (ngSubmit)="submitPaymentAudit()">
                <header class="sheet-head">
                  <div>
                    <p class="sheet-note">Заказ №{{ link.orderId || '-' }} · счёт №{{ link.id }}</p>
                    <h2>{{ paymentAuditAction() === 'contractor' ? 'Сверить поступление' : 'Платежа нет' }}</h2>
                  </div>
                  <button class="icon-button" type="button" (click)="closePaymentAudit()" [disabled]="mutatingId() === link.id" aria-label="Закрыть">
                    <span class="material-icons-sharp">close</span>
                  </button>
                </header>

                <section class="sheet-form-content tbank-audit-form">
                  <p class="audit-explanation">
                    @if (paymentAuditAction() === 'contractor') {
                      Укажите общую сумму подтверждённых поступлений именно по этому счёту после проверки выписки получателя. Максимум {{ money(link.amount) }}.
                    } @else {
                      Укажите, выписку за какой период и какой счёт или карту получателя проверили. Полный номер карты не нужен. Закроется только инструкция; статус заказа не изменится.
                    }
                  </p>
                  @if (paymentAuditAction() === 'contractor') {
                    <label class="sheet-field">
                      <span>Всего поступило по этому счёту, ₽</span>
                      <input name="auditAmount" inputmode="decimal" type="text" [ngModel]="paymentAuditAmount()" (ngModelChange)="paymentAuditAmount.set($event || '')" autocomplete="off" placeholder="как в выписке получателя" required>
                    </label>
                    <label class="sheet-field">
                      <span>Дата и время поступления по выписке</span>
                      <input name="auditEffectiveAt" type="datetime-local" [ngModel]="paymentAuditEffectiveAt()" (ngModelChange)="paymentAuditEffectiveAt.set($event || '')" required>
                    </label>
                  }
                  <label class="sheet-field">
                    <span>{{ paymentAuditAction() === 'contractor' ? 'Основание сверки' : 'Заметка для истории проверки' }}</span>
                    <textarea name="auditNote" [ngModel]="paymentAuditNote()" (ngModelChange)="paymentAuditNote.set($event || '')" required></textarea>
                  </label>
                  <label class="audit-statement">
                    <input name="auditStatement" type="checkbox" [ngModel]="paymentAuditStatementChecked()" (ngModelChange)="paymentAuditStatementChecked.set($event === true)">
                    <span>{{ paymentAuditAction() === 'contractor'
                      ? 'Я проверил(а) выписку получателя и подтверждаю, что перевод относится именно к этому счёту.'
                      : 'Я проверил(а) выписку получателя: перевода по этому заказу нет.' }}</span>
                  </label>
                  @if (paymentAuditError()) {
                    <p class="audit-error" role="alert">{{ paymentAuditError() }}</p>
                  }
                </section>

                <div class="sheet-actions">
                  <button class="secondary" type="button" (click)="closePaymentAudit()" [disabled]="mutatingId() === link.id">Отмена</button>
                  <button type="submit" [class.danger]="paymentAuditAction() === 'unpaid'" [disabled]="mutatingId() === link.id || !paymentAuditNote().trim() || !paymentAuditStatementChecked() || (paymentAuditAction() === 'contractor' && (confirmedTotalKopecks(paymentAuditAmount(), link.amountKopecks) === null || !validReceiptEffectiveAt(paymentAuditEffectiveAt())))">
                    {{ mutatingId() === link.id ? 'Сохраняю' : (paymentAuditAction() === 'contractor' ? 'Подтвердить' : 'Закрыть инструкцию') }}
                  </button>
                </div>
              </form>
            }
          </ng-template>
        </ion-modal>
      </ion-content>
    </div>
  `,
  styles: [`
    :host { display: contents; }

    ion-content {
      --background: var(--otziv-background);
    }

    .tbank-page {
      display: flex;
      height: 100%;
      max-width: 44rem;
      width: 100%;
      min-height: 0;
      --otziv-status-tile-min: 8.2rem;
      margin: 0 auto;
      flex-direction: column;
      gap: var(--otziv-page-gap, 0.65rem);
      padding: var(--otziv-page-padding-y, 0.75rem) var(--otziv-page-padding-x, 0.75rem) calc(var(--otziv-page-padding-bottom, 0.7rem) + env(safe-area-inset-bottom));
      overflow: hidden;
    }

    .mode-scroll,
    .status-scroll,
    .payment-list {
      display: grid;
      grid-auto-flow: column;
      overflow-x: auto;
      scrollbar-width: none;
    }

    .mode-scroll::-webkit-scrollbar,
    .status-scroll::-webkit-scrollbar,
    .payment-list::-webkit-scrollbar {
      display: none;
    }

    .mode-scroll,
    .status-scroll {
      display: flex;
      gap: 0.5rem;
      flex: 0 0 auto;
      margin-inline: -0.15rem;
      overflow-x: auto;
      padding: 0 0.15rem 0.08rem;
      scroll-snap-type: x proximity;
    }

    .metric-tile {
      display: grid;
      grid-template-columns: auto 1fr;
      grid-template-rows: auto auto;
      align-items: center;
      flex: 0 0 7.3rem;
      min-height: 3.45rem;
      min-width: 0;
      border: 1px solid var(--tile-border, rgba(116, 154, 207, 0.28));
      border-radius: 0.9rem;
      padding: 0.48rem 0.6rem;
      color: var(--otziv-dark);
      background: linear-gradient(145deg, var(--tile-bg, #ffffff), rgba(255, 255, 255, 0.96));
      box-shadow: 0 0.5rem 1.2rem rgba(31, 44, 71, 0.055);
      font: inherit;
      scroll-snap-align: start;
      text-align: left;
    }

    .metric-tile.active {
      box-shadow: inset 0 0 0 1px rgba(116, 154, 207, 0.18), 0 0.55rem 1.25rem rgba(31, 44, 71, 0.07);
    }

    .metric-tile .material-icons-sharp {
      grid-row: 1 / 3;
      display: grid;
      width: 1.9rem;
      height: 1.9rem;
      place-items: center;
      border-radius: 0.72rem;
      color: var(--tile-icon, var(--otziv-primary));
      background: var(--tile-icon-bg, rgba(116, 154, 207, 0.14));
      font-size: 1.02rem;
    }

    .metric-tile strong,
    .metric-tile small {
      min-width: 0;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
    }

    .metric-tile strong {
      color: var(--otziv-dark);
      align-self: end;
      font-size: 1.02rem;
      font-weight: 900;
      line-height: 1;
    }

    .metric-tile small {
      align-self: start;
      color: var(--otziv-info);
      font-size: 0.63rem;
      font-weight: 900;
      line-height: 1;
    }

    .tone-blue { --tile-border: rgba(116, 154, 207, 0.42); --tile-bg: #f3f8ff; --tile-icon: var(--otziv-primary); --tile-icon-bg: rgba(116, 154, 207, 0.16); }
    .tone-green { --tile-border: rgba(68, 158, 133, 0.34); --tile-bg: #f2fff9; --tile-icon: #3c9d87; --tile-icon-bg: rgba(68, 158, 133, 0.14); }
    .tone-yellow { --tile-border: rgba(218, 168, 36, 0.38); --tile-bg: #fffaf0; --tile-icon: #b7891e; --tile-icon-bg: rgba(218, 168, 36, 0.16); }
    .tone-red { --tile-border: rgba(239, 52, 95, 0.34); --tile-bg: #fff5f7; --tile-icon: var(--otziv-danger); --tile-icon-bg: rgba(239, 52, 95, 0.12); }
    .tone-teal { --tile-border: rgba(47, 159, 149, 0.32); --tile-bg: #f4fffd; --tile-icon: #2f9f95; --tile-icon-bg: rgba(47, 159, 149, 0.13); }
    .tone-gray { --tile-border: rgba(135, 151, 178, 0.26); --tile-bg: #f8fafc; --tile-icon: var(--otziv-info); --tile-icon-bg: rgba(135, 151, 178, 0.13); }

    .search-strip,
    .date-strip,
    .mobile-pagination,
    .launch-card,
    .bank-card,
    .manager-save-card {
      border: 1px solid rgba(135, 151, 178, 0.14);
      border-radius: 1.05rem;
      background: linear-gradient(135deg, rgba(255, 255, 255, 0.96), rgba(244, 247, 252, 0.9));
      box-shadow: 0 0.5rem 1.3rem rgba(31, 44, 71, 0.055);
    }

    .search-strip {
      display: grid;
      grid-template-columns: minmax(0, 1fr) auto auto auto;
      align-items: center;
      gap: 0.45rem;
      flex: 0 0 auto;
      border-color: rgba(103, 116, 131, 0.16);
      border-radius: 1rem;
      padding: 0.48rem;
      background: linear-gradient(155deg, var(--otziv-white) 0%, var(--otziv-tone-walk-surface) 100%);
      box-shadow: 0 0.8rem 1.6rem rgba(132, 139, 200, 0.1);
    }

    .search-strip label,
    .date-strip label {
      display: grid;
      grid-template-columns: auto minmax(0, 1fr);
      min-width: 0;
      align-items: center;
      gap: 0.45rem;
      min-height: 2.42rem;
      border: 1px solid rgba(103, 116, 131, 0.14);
      border-radius: 0.82rem;
      padding: 0 0.7rem;
      background: var(--otziv-white);
    }

    .search-strip input,
    .date-strip input,
    .manager-row select {
      min-width: 0;
      width: 100%;
      border: 0;
      outline: 0;
      color: var(--otziv-dark);
      background: transparent;
      font: 900 0.82rem/1 var(--otziv-font-family);
    }

    .search-strip input {
      height: 2.4rem;
    }

    .search-strip .material-icons-sharp,
    .date-strip span {
      color: var(--otziv-info);
      font-size: 1.12rem;
      font-weight: 900;
    }

    .date-strip {
      display: grid;
      grid-template-columns: repeat(2, minmax(0, 1fr));
      gap: 0.48rem;
      flex: 0 0 auto;
      padding: 0.5rem;
    }

    .date-strip label {
      height: 2.4rem;
    }

    .date-strip span {
      font-size: 0.66rem;
    }

    .icon-button,
    .page-button {
      display: grid;
      width: 2.45rem;
      height: 2.45rem;
      min-width: 2.45rem;
      place-items: center;
      border: 0;
      border-radius: 0.82rem;
      color: var(--otziv-primary);
      background: linear-gradient(145deg, rgba(108, 155, 207, 0.16) 0%, var(--otziv-white) 92%);
      font: inherit;
      font-weight: 900;
    }

    .date-filter-button.active {
      color: var(--otziv-dark);
      background: linear-gradient(145deg, rgba(247, 208, 96, 0.24) 0%, var(--otziv-white) 92%);
      box-shadow: inset 0 0 0 1px rgba(218, 168, 36, 0.24);
    }

    .inline-alert {
      display: flex;
      align-items: center;
      gap: 0.5rem;
      border: 1px solid rgba(239, 52, 95, 0.24);
      border-radius: 0.9rem;
      padding: 0.65rem 0.75rem;
      color: var(--otziv-danger);
      background: rgba(239, 52, 95, 0.1);
      font: inherit;
      font-size: 0.76rem;
      font-weight: 900;
    }

    .bank-top-block {
      flex: 0 1 auto;
      min-height: 0;
      max-height: 25vh;
      overflow-y: auto;
      overscroll-behavior: contain;
    }

    .payment-list {
      grid-auto-columns: var(--otziv-board-card-width, minmax(14.3rem, 65vw));
      gap: var(--otziv-list-gap, 0.58rem);
      flex: 1 1 0;
      height: 100%;
      min-height: 0;
      align-items: stretch;
    }

    .payment-card,
    .profile-card,
    .manager-row,
    .empty-state {
      border: 1px solid var(--card-border, rgba(135, 151, 178, 0.2));
      border-radius: 1rem;
      background: linear-gradient(145deg, var(--card-bg, #ffffff), rgba(248, 251, 255, 0.96));
      box-shadow: 0 0.7rem 1.7rem rgba(31, 44, 71, 0.065);
    }

    .payment-card {
      --card-border: var(--tile-border, rgba(135, 151, 178, 0.2));
      --card-bg: var(--tile-bg, #ffffff);
      display: flex;
      height: 100%;
      min-height: 0;
      min-width: 0;
      align-self: stretch;
      flex-direction: column;
      justify-content: flex-start;
      gap: var(--otziv-card-gap, 0.34rem);
      overflow-x: hidden;
      overflow-y: auto;
      padding: var(--otziv-card-padding, 0.66rem);
    }

    .recipient-card {
      flex: 0 0 auto;
      height: auto;
      min-height: 8.2rem;
      align-self: stretch;
    }

    .payment-card header,
    .profile-card header,
    .bank-card,
    .manager-save-card,
    .manager-row {
      display: grid;
      min-width: 0;
      align-items: center;
      gap: 0.58rem;
    }

    .payment-card header {
      grid-template-columns: minmax(0, 1fr) auto;
    }

    .payment-card h2,
    .profile-card h2,
    .bank-card h2,
    .manager-save-card h2 {
      margin: 0;
      overflow: hidden;
      color: var(--otziv-dark);
      font-family: var(--otziv-card-title-font);
      font-size: 0.98rem;
      font-weight: 900;
      line-height: 1.05;
      text-overflow: ellipsis;
      white-space: nowrap;
    }

    .payment-card small,
    .profile-card small,
    .bank-card small,
    .manager-row small,
    .manager-save-card p {
      display: block;
      overflow: hidden;
      color: var(--otziv-info);
      font-size: 0.6rem;
      font-weight: 900;
      line-height: 1.25;
      text-overflow: ellipsis;
      white-space: nowrap;
    }

    .status-pill {
      display: inline-flex;
      min-height: 1.65rem;
      align-items: center;
      justify-content: center;
      border-radius: 999px;
      padding: 0 0.5rem;
      font-size: 0.58rem;
      font-weight: 900;
      white-space: nowrap;
    }

    .status-pill.paid { color: #267d68; background: rgba(68, 158, 133, 0.14); }
    .status-pill.refunded { color: #315f97; background: rgba(116, 154, 207, 0.16); }
    .status-pill.manual { color: #87651d; background: rgba(218, 168, 36, 0.18); }
    .status-pill.failed { color: var(--otziv-danger); background: rgba(239, 52, 95, 0.12); }
    .status-pill.neutral { color: #87651d; background: rgba(218, 168, 36, 0.16); }

    .payment-context-row {
      display: grid;
      grid-template-columns: minmax(0, 1fr);
      gap: 0.42rem;
    }

    .payment-context-row span {
      display: flex;
      min-width: 0;
      min-height: 2.35rem;
      flex-direction: column;
      justify-content: center;
      border: 1px solid rgba(116, 154, 207, 0.18);
      border-radius: 0.75rem;
      padding: 0.34rem 0.48rem;
      background: rgba(255, 255, 255, 0.78);
    }

    .payment-context-row span:only-child {
      grid-column: 1 / -1;
    }

    .amount-row,
    .meta-grid {
      display: grid;
      grid-template-columns: repeat(2, minmax(0, 1fr));
      gap: 0.42rem;
    }

    .amount-row span,
    .meta-grid span {
      display: flex;
      min-width: 0;
      min-height: 2.02rem;
      flex-direction: column;
      justify-content: center;
      border: 1px solid rgba(135, 151, 178, 0.18);
      border-radius: 0.75rem;
      padding: 0.34rem 0.48rem;
      background: rgba(255, 255, 255, 0.72);
    }

    .amount-row strong,
    .meta-grid strong,
    .manager-row strong {
      overflow: hidden;
      color: var(--otziv-dark);
      font-size: 0.74rem;
      font-weight: 850;
      line-height: 1.08;
      text-overflow: ellipsis;
      white-space: nowrap;
    }

    .meta-grid strong {
      overflow-wrap: anywhere;
      white-space: normal;
      line-height: 1.2;
    }

    .amount-row small,
    .meta-grid small,
    .payment-context-row small {
      font-size: 0.62rem;
      font-weight: 900;
      line-height: 1.18;
    }

    .payment-context-row strong {
      color: var(--otziv-dark);
      font-size: 0.74rem;
      font-weight: 900;
      line-height: 1.2;
      overflow-wrap: anywhere;
    }

    .copy-line {
      display: inline-flex;
      min-height: 1.9rem;
      min-width: 0;
      align-items: center;
      justify-content: center;
      gap: 0.28rem;
      border: 1px solid rgba(135, 151, 178, 0.22);
      border-radius: 999px;
      padding: 0 0.5rem;
      color: #315f97;
      background: linear-gradient(145deg, var(--otziv-white) 0%, var(--otziv-muted-surface) 100%);
      font: inherit;
      font-size: 0.66rem;
      font-weight: 900;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
    }

    .copy-line.email {
      color: #315f97;
    }

    .copy-line.manual {
      color: #87651d;
      border-color: rgba(218, 168, 36, 0.36);
      background: linear-gradient(145deg, #fffaf0 0%, var(--otziv-white) 100%);
    }

    .copy-line:disabled {
      opacity: 1;
      color: var(--otziv-info);
      background: linear-gradient(145deg, rgba(255, 255, 255, 0.88), rgba(237, 242, 249, 0.86));
    }

    .copy-line .material-icons-sharp {
      flex: 0 0 auto;
      font-size: 0.9rem;
    }

    .error-text {
      display: flex;
      align-items: flex-start;
      gap: 0.32rem;
      margin: 0;
      max-height: 2.2rem;
      overflow: hidden;
      border-radius: 0.7rem;
      padding: 0.38rem 0.48rem;
      color: var(--otziv-danger);
      background: rgba(239, 52, 95, 0.1);
      font-size: 0.58rem;
      font-weight: 900;
      line-height: 1.18;
    }

    .error-text .material-icons-sharp {
      font-size: 0.82rem;
    }

    .manual-note {
      display: grid;
      gap: 0.12rem;
      border: 1px solid rgba(218, 168, 36, 0.22);
      border-radius: 0.75rem;
      padding: 0.42rem 0.5rem;
      background: rgba(255, 250, 240, 0.72);
    }

    .manual-note strong,
    .manual-note small {
      overflow-wrap: anywhere;
    }

    .manual-note strong {
      color: var(--otziv-dark);
      font-size: 0.68rem;
      font-weight: 900;
    }

    .manual-note small {
      color: var(--otziv-info);
      font-size: 0.58rem;
      font-weight: 850;
    }

    .payment-card footer {
      display: flex;
      flex-wrap: wrap;
      gap: 0.34rem;
      margin-top: auto;
    }

    .payment-card footer button,
    .manager-save-card button {
      display: inline-flex;
      min-width: 0;
      min-height: 1.82rem;
      align-items: center;
      justify-content: center;
      gap: 0.2rem;
      border: 1px solid rgba(135, 151, 178, 0.24);
      border-radius: 999px;
      padding: 0 0.42rem;
      color: #315f97;
      background: linear-gradient(145deg, var(--otziv-white) 0%, var(--otziv-muted-surface) 100%);
      font: inherit;
      font-size: 0.6rem;
      font-weight: 900;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
      flex: 1 1 4.3rem;
    }

    .payment-card footer button:disabled {
      opacity: 1;
      color: var(--otziv-info);
      background: linear-gradient(145deg, rgba(255, 255, 255, 0.82), rgba(237, 242, 249, 0.78));
    }

    .payment-card footer .material-icons-sharp {
      flex: 0 0 auto;
      font-size: 0.88rem;
    }

    .payment-card footer .refund {
      color: #315f97;
      border-color: rgba(218, 168, 36, 0.36);
    }

    .payment-card footer .confirm {
      color: #267d68;
      border-color: rgba(68, 158, 133, 0.34);
    }

    .payment-card footer .receipt {
      color: #315f97;
      border-color: rgba(116, 154, 207, 0.38);
    }

    button:disabled {
      opacity: 0.52;
    }

    .tbank-bottom-controls {
      flex: 0 0 auto;
      border: 1px solid var(--otziv-tone-walk-border);
      background: linear-gradient(155deg, var(--otziv-white) 0%, var(--otziv-tone-walk-surface) 100%);
      box-shadow: 0 0.5rem 1.3rem rgba(31, 44, 71, 0.055);
    }

    .tbank-bottom-controls .expand-list-button,
    .tbank-bottom-controls .lead-pager button {
      background: linear-gradient(145deg, rgba(108, 155, 207, 0.16) 0%, var(--otziv-white) 92%);
    }

    .tbank-bottom-controls .lead-pager span {
      min-width: 3.2rem;
    }

    .tbank-date-sheet-body {
      height: 100%;
      grid-template-rows: auto minmax(0, 1fr) auto;
    }

    .tbank-date-form {
      align-content: start;
      gap: 0.72rem;
    }

    .tbank-date-actions {
      grid-template-columns: repeat(3, minmax(0, 1fr));
    }

    .tbank-audit-sheet {
      --height: min(75vh, 34rem);
    }

    .tbank-audit-sheet-body {
      height: 100%;
      grid-template-rows: auto minmax(0, 1fr) auto;
    }

    .tbank-audit-form {
      align-content: start;
      gap: 0.7rem;
      overflow-y: auto;
    }

    .audit-explanation,
    .audit-error {
      margin: 0;
      font-size: 0.76rem;
      line-height: 1.35;
    }

    .audit-explanation { color: var(--otziv-info); }
    .audit-error { color: var(--otziv-danger); font-weight: 800; }
    .audit-statement { display: flex; gap: .55rem; align-items: flex-start; font-size: .8rem; line-height: 1.35; }
    .audit-statement input { flex: 0 0 auto; width: 1.15rem; height: 1.15rem; margin: .1rem 0 0; }

    .recipient-list,
    .launch-list,
    .task-list,
    .profile-list,
    .manager-profile-list {
      display: flex;
      flex: 1 1 0;
      min-height: 0;
      flex-direction: column;
      gap: 0.58rem;
      overflow-y: auto;
      padding: 0.02rem 0.02rem 0.25rem;
      scrollbar-width: none;
    }

    .recipient-list::-webkit-scrollbar,
    .launch-list::-webkit-scrollbar,
    .task-list::-webkit-scrollbar,
    .profile-list::-webkit-scrollbar,
    .manager-profile-list::-webkit-scrollbar {
      display: none;
    }

    .launch-card {
      display: grid;
      flex: 0 0 auto;
      gap: 0.58rem;
      min-width: 0;
      padding: 0.72rem;
    }

    .launch-summary-card header,
    .launch-card h3 {
      display: grid;
      grid-template-columns: auto minmax(0, 1fr);
      align-items: center;
      gap: 0.5rem;
      margin: 0;
    }

    .launch-summary-card header > .material-icons-sharp,
    .launch-card h3 > span {
      display: grid;
      width: 2rem;
      height: 2rem;
      place-items: center;
      border-radius: 0.75rem;
      color: var(--otziv-primary);
      background: rgba(116, 154, 207, 0.14);
      font-size: 1rem;
      font-weight: 950;
    }

    .launch-card h3 {
      color: var(--otziv-dark);
      font-size: 0.82rem;
      font-weight: 950;
      line-height: 1.15;
    }

    .launch-card p,
    .launch-card h2,
    .launch-card small,
    .saving-note {
      margin: 0;
    }

    .launch-card p {
      color: var(--otziv-info);
      font-size: 0.62rem;
      font-weight: 950;
      text-transform: uppercase;
    }

    .launch-card h2 {
      color: var(--otziv-dark);
      font-size: 0.96rem;
      font-weight: 950;
      line-height: 1.08;
    }

    .launch-card small,
    .saving-note {
      color: var(--otziv-info);
      font-size: 0.62rem;
      font-weight: 850;
      line-height: 1.28;
    }

    .saving-note {
      border-radius: 0.72rem;
      padding: 0.42rem 0.55rem;
      background: rgba(116, 154, 207, 0.12);
      text-align: center;
    }

    .segmented {
      display: grid;
      overflow: hidden;
      border: 1px solid rgba(135, 151, 178, 0.22);
      border-radius: 0.78rem;
      background: var(--otziv-field-background);
    }

    .segmented.two {
      grid-template-columns: repeat(2, minmax(0, 1fr));
    }

    .segmented.four {
      grid-template-columns: repeat(2, minmax(0, 1fr));
    }

    .segmented button {
      display: inline-flex;
      min-width: 0;
      min-height: 2.25rem;
      align-items: center;
      justify-content: center;
      gap: 0.22rem;
      border: 0;
      border-right: 1px solid rgba(135, 151, 178, 0.16);
      border-radius: 0;
      padding: 0 0.36rem;
      color: var(--otziv-info);
      background: transparent;
      font: inherit;
      font-size: 0.64rem;
      font-weight: 900;
      line-height: 1.05;
      text-align: center;
    }

    .segmented.four button:nth-child(2n),
    .segmented button:last-child {
      border-right: 0;
    }

    .segmented.four button:nth-child(n + 3) {
      border-top: 1px solid rgba(135, 151, 178, 0.16);
    }

    .segmented button.active {
      color: #fff;
      background: var(--otziv-primary);
    }

    .segmented button:disabled,
    .toggle-row input:disabled {
      cursor: not-allowed;
      opacity: 0.55;
    }

    .segmented .material-icons-sharp {
      flex: 0 0 auto;
      font-size: 0.9rem;
    }

    .toggle-row {
      display: grid;
      grid-template-columns: minmax(0, 1fr) auto;
      align-items: center;
      gap: 0.55rem;
      border: 1px solid rgba(135, 151, 178, 0.16);
      border-radius: 0.78rem;
      padding: 0.52rem 0.58rem;
      background: rgba(255, 255, 255, 0.72);
    }

    .toggle-row > span {
      display: grid;
      gap: 0.06rem;
      min-width: 0;
    }

    .toggle-row strong {
      color: var(--otziv-dark);
      font-size: 0.72rem;
      font-weight: 950;
      line-height: 1.1;
    }

    .toggle-row input {
      width: 1.25rem;
      height: 1.25rem;
      accent-color: var(--otziv-primary);
    }

    .bank-card {
      grid-template-columns: auto minmax(0, 1fr) auto;
      flex: 0 0 auto;
      padding: 0.7rem;
    }

    .bank-card > .material-icons-sharp,
    .profile-card header > .material-icons-sharp {
      display: grid;
      width: 2.15rem;
      height: 2.15rem;
      place-items: center;
      border-radius: 0.78rem;
      color: var(--otziv-primary);
      background: rgba(116, 154, 207, 0.14);
      font-size: 1.1rem;
    }

    .bank-card p,
    .manager-save-card p {
      margin: 0;
      text-transform: uppercase;
    }

    .profile-card {
      display: flex;
      flex-direction: column;
      gap: 0.62rem;
      padding: 0.72rem;
    }

    .profile-card.disabled {
      opacity: 0.68;
    }

    .manual-task-card.disabled {
      opacity: 0.72;
    }

    .manual-task-edit-card,
    .manual-task-accounting-preview {
      display: grid;
      gap: .55rem;
      border: 1px solid rgba(69, 158, 133, .22);
      border-radius: .8rem;
      padding: .7rem;
      background: rgba(69, 158, 133, .06);
    }

    .manual-task-accounting-note,
    .manual-task-accounting-preview small {
      color: var(--otziv-info);
      font-weight: 800;
    }

    .manual-task-accounting-warning {
      color: #a83f47 !important;
      font-weight: 900 !important;
    }

    .manual-task-accounting-ack {
      display: grid !important;
      grid-template-columns: auto minmax(0, 1fr);
      align-items: flex-start;
      gap: .5rem !important;
    }

    .manual-task-accounting-ack input {
      width: 1.1rem !important;
      height: 1.1rem;
      min-height: 0 !important;
    }

    .profile-card header {
      grid-template-columns: auto minmax(0, 1fr) auto;
    }

    .manager-save-card {
      grid-template-columns: minmax(0, 1fr) auto;
      flex: 0 0 auto;
      padding: 0.72rem;
    }

    .manager-save-card button {
      min-height: 2.35rem;
      border-color: rgba(116, 154, 207, 0.42);
      background: var(--otziv-primary);
      color: #fff;
      padding-inline: 0.78rem;
    }

    .manual-limit-box,
    .profile-field {
      display: grid;
      gap: 0.32rem;
      min-width: 0;
    }

    .manual-limit-box {
      border: 1px solid rgba(135, 151, 178, 0.16);
      border-radius: 0.78rem;
      padding: 0.52rem;
      background: rgba(255, 255, 255, 0.72);
    }

    .manual-limit-box strong {
      color: var(--otziv-dark);
      font-size: 0.74rem;
      font-weight: 950;
    }

    .manual-limit-box small,
    .profile-field span {
      color: var(--otziv-info);
      font-size: 0.6rem;
      font-weight: 900;
      line-height: 1.2;
    }

    .limit-bar {
      overflow: hidden;
      height: 0.42rem;
      border-radius: 999px;
      background: rgba(135, 151, 178, 0.14);
    }

    .limit-bar span {
      display: block;
      height: 100%;
      border-radius: inherit;
      background: #d6a000;
    }

    .profile-field input,
    .profile-field select {
      min-height: 2.2rem;
      min-width: 0;
      border: 1px solid rgba(135, 151, 178, 0.22);
      border-radius: 0.78rem;
      padding: 0 0.66rem;
      color: var(--otziv-dark);
      background: var(--otziv-white);
      font: 900 0.74rem/1 var(--otziv-font-family);
    }

    .task-actions {
      display: flex;
      flex-wrap: wrap;
      gap: 0.34rem;
      margin-top: 0.12rem;
    }

    .task-actions button {
      display: inline-flex;
      min-width: 0;
      min-height: 2rem;
      align-items: center;
      justify-content: center;
      gap: 0.22rem;
      border: 1px solid rgba(135, 151, 178, 0.24);
      border-radius: 999px;
      padding: 0 0.55rem;
      color: #315f97;
      background: linear-gradient(145deg, var(--otziv-white) 0%, var(--otziv-muted-surface) 100%);
      font: inherit;
      font-size: 0.62rem;
      font-weight: 900;
      flex: 1 1 5.6rem;
    }

    .task-actions .material-icons-sharp {
      font-size: 0.9rem;
    }

    .task-actions .confirm {
      color: #267d68;
      border-color: rgba(68, 158, 133, 0.34);
    }

    .task-actions .refund {
      color: var(--otziv-danger);
      border-color: rgba(239, 52, 95, 0.28);
    }

    .manager-row {
      grid-template-columns: minmax(0, 1fr);
      align-items: stretch;
      padding: 0.72rem;
    }

    .manager-row span {
      min-width: 0;
    }

    .manager-row select {
      height: 2.35rem;
      border: 1px solid rgba(135, 151, 178, 0.22);
      border-radius: 0.78rem;
      padding: 0 0.72rem;
      background: var(--otziv-white);
    }

    .empty-state {
      display: grid;
      min-height: 12rem;
      place-items: center;
      padding: 1rem;
      color: var(--otziv-info);
      font-size: 0.82rem;
      font-weight: 900;
      text-align: center;
    }

    .empty-state .material-icons-sharp {
      color: var(--otziv-primary);
      font-size: 2rem;
    }

    :host-context(body.otziv-dark-theme) .metric-tile,
    :host-context(body.otziv-dark-theme) .search-strip,
    :host-context(body.otziv-dark-theme) .date-strip,
    :host-context(body.otziv-dark-theme) .tbank-bottom-controls,
    :host-context(body.otziv-dark-theme) .launch-card,
    :host-context(body.otziv-dark-theme) .payment-card,
    :host-context(body.otziv-dark-theme) .profile-card,
    :host-context(body.otziv-dark-theme) .bank-card,
    :host-context(body.otziv-dark-theme) .manager-save-card,
    :host-context(body.otziv-dark-theme) .manager-row,
    :host-context(body.otziv-dark-theme) .empty-state {
      background: linear-gradient(145deg, rgba(31, 38, 41, 0.98), rgba(22, 27, 29, 0.96));
      border-color: rgba(151, 169, 183, 0.18);
      box-shadow: none;
    }

    :host-context(body.otziv-dark-theme) .search-strip label,
    :host-context(body.otziv-dark-theme) .date-strip label,
    :host-context(body.otziv-dark-theme) .payment-context-row span,
    :host-context(body.otziv-dark-theme) .amount-row span,
    :host-context(body.otziv-dark-theme) .meta-grid span,
    :host-context(body.otziv-dark-theme) .copy-line,
    :host-context(body.otziv-dark-theme) .manual-note,
    :host-context(body.otziv-dark-theme) .manual-limit-box,
    :host-context(body.otziv-dark-theme) .toggle-row,
    :host-context(body.otziv-dark-theme) .profile-field input,
    :host-context(body.otziv-dark-theme) .profile-field select,
    :host-context(body.otziv-dark-theme) .task-actions button,
    :host-context(body.otziv-dark-theme) .payment-card footer button,
    :host-context(body.otziv-dark-theme) .manager-row select {
      background: #151b1d;
      border-color: rgba(151, 169, 183, 0.2);
      color: var(--otziv-dark);
    }

    :host-context(body.otziv-dark-theme) .status-pill.paid {
      color: #83e0cd;
      background: rgba(74, 198, 177, 0.18);
    }

    :host-context(body.otziv-dark-theme) .status-pill.refunded {
      color: #a2c5f2;
      background: rgba(116, 154, 207, 0.2);
    }

    :host-context(body.otziv-dark-theme) .status-pill.manual,
    :host-context(body.otziv-dark-theme) .status-pill.neutral {
      color: #e4c981;
      background: rgba(218, 168, 36, 0.18);
    }

    /* ---- «Решить» -------------------------------------------------------------------------------------- */

    .bank-inbox {
      display: flex;
      flex: 1 1 0;
      min-height: 0;
      flex-direction: column;
      gap: 0.58rem;
      overflow-y: auto;
      padding: 0.02rem 0.02rem 0.25rem;
      scrollbar-width: none;
    }

    .bank-inbox[hidden] { display: none; }
    .bank-inbox::-webkit-scrollbar { display: none; }
    .bank-inbox > * { flex: 0 0 auto; }

    /* ---- The journal: short rows; a row opens the sheet of the payment ---------------------------------- */

    .pay-rows {
      display: flex;
      flex: 1 1 0;
      min-height: 0;
      flex-direction: column;
      gap: 0.45rem;
      overflow-y: auto;
      padding: 0.02rem 0.02rem 0.25rem;
      scrollbar-width: none;
    }

    .pay-rows::-webkit-scrollbar { display: none; }
    .pay-rows > .empty-state { flex: 0 0 auto; }

    .pay-row {
      --pay-accent: rgba(135, 151, 178, 0.45);
      display: grid;
      flex: 0 0 auto;
      gap: 0.28rem;
      width: 100%;
      min-width: 0;
      min-height: 3.6rem;
      border: 1px solid rgba(135, 151, 178, 0.22);
      border-left: 4px solid var(--pay-accent);
      border-radius: 0.9rem;
      padding: 0.55rem 0.7rem;
      color: var(--otziv-dark);
      background: linear-gradient(145deg, var(--otziv-white), rgba(248, 251, 255, 0.96));
      box-shadow: 0 0.4rem 1rem rgba(31, 44, 71, 0.05);
      font: inherit;
      text-align: left;
    }

    .pay-row.tone-paid { --pay-accent: #49a88c; }
    .pay-row.tone-wait { --pay-accent: #d9a826; }
    .pay-row.tone-returned { --pay-accent: #749acf; }
    .pay-row.tone-problem { --pay-accent: var(--otziv-danger); }

    .pay-row-top,
    .pay-row-bottom {
      display: flex;
      min-width: 0;
      align-items: baseline;
      justify-content: space-between;
      gap: 0.5rem;
    }

    .pay-row-bottom { align-items: center; justify-content: flex-start; flex-wrap: wrap; gap: 0.25rem 0.45rem; }

    .pay-row-title {
      min-width: 0;
      overflow: hidden;
      font-size: 0.9rem;
      font-weight: 800;
      line-height: 1.25;
      text-overflow: ellipsis;
      white-space: nowrap;
    }

    .pay-row-amount {
      flex: none;
      font-size: 0.9rem;
      font-weight: 800;
      font-variant-numeric: tabular-nums;
      white-space: nowrap;
    }

    .pay-row-status {
      flex: none;
      border-radius: 999px;
      padding: 0.12rem 0.5rem;
      color: #87651d;
      background: rgba(218, 168, 36, 0.16);
      font-size: 0.68rem;
      font-weight: 800;
      line-height: 1.4;
    }

    .pay-row-status.tone-paid { color: #267d68; background: rgba(68, 158, 133, 0.14); }
    .pay-row-status.tone-returned { color: #315f97; background: rgba(116, 154, 207, 0.16); }
    .pay-row-status.tone-problem { color: var(--otziv-danger); background: rgba(239, 52, 95, 0.12); }
    .pay-row-status.tone-quiet { color: var(--otziv-info); background: rgba(135, 151, 178, 0.14); }

    .pay-row-facts {
      min-width: 0;
      /* Beside a short status, under a long one: never a narrow column of three lines. */
      flex: 1 1 12rem;
      color: var(--otziv-info);
      font-size: 0.72rem;
      line-height: 1.35;
      overflow-wrap: anywhere;
    }

    .tbank-payment-sheet { --height: min(88vh, 46rem); }
    .tbank-payment-sheet-body { height: 100%; grid-template-rows: auto minmax(0, 1fr); }
    .tbank-payment-sheet-content { align-content: start; overflow-y: auto; }

    /* The card was drawn for a narrow carousel tile; in the sheet it reads at the size of a window. */
    .tbank-payment-sheet-content .payment-card {
      height: auto;
      overflow: visible;
      gap: 0.6rem;
      border: 0;
      padding: 0;
      background: transparent;
      box-shadow: none;
    }

    .tbank-payment-sheet-content .payment-card small { font-size: 0.7rem; font-weight: 700; white-space: normal; }
    .tbank-payment-sheet-content .payment-card strong { overflow-wrap: anywhere; }
    .tbank-payment-sheet-content .payment-card footer { margin-top: 0.2rem; gap: 0.45rem; }

    .tbank-payment-sheet-content .payment-card footer button {
      min-height: 2.75rem;
      flex: 1 1 8rem;
      border-radius: 0.8rem;
      padding: 0 0.7rem;
      font-size: 0.8rem;
      font-weight: 800;
    }

    .tbank-payment-sheet-content .payment-card footer .material-icons-sharp { font-size: 1.05rem; }
    .tbank-payment-sheet-content .copy-line { min-height: 2.6rem; border-radius: 0.8rem; font-size: 0.82rem; }

    .pay-card-sum {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      justify-content: space-between;
      gap: 0.35rem 0.6rem;
    }

    .pay-card-sum strong { font-size: 1.4rem; font-weight: 800; font-variant-numeric: tabular-nums; }
    .pay-card-sum .pay-row-status { font-size: 0.74rem; }
    .pay-card-route { margin: 0; font-size: 0.84rem; font-weight: 700; line-height: 1.35; overflow-wrap: anywhere; }

    .receipt-line {
      display: flex;
      align-items: flex-start;
      gap: 0.35rem;
      margin: 0;
      color: #267d68;
      font-size: 0.8rem;
      line-height: 1.4;
      overflow-wrap: anywhere;
    }

    .receipt-line .material-icons-sharp { flex: none; font-size: 1.05rem; }
    .receipt-line.receipt-quiet { color: var(--otziv-info); }

    /* ---- «Итоги» ----------------------------------------------------------------------------------------- */

    .totals-list {
      display: flex;
      flex: 1 1 0;
      min-height: 0;
      flex-direction: column;
      gap: 0.58rem;
      overflow-y: auto;
      padding: 0.02rem 0.02rem 0.25rem;
      scrollbar-width: none;
    }

    .totals-list::-webkit-scrollbar { display: none; }

    .totals-block {
      display: grid;
      flex: 0 0 auto;
      min-width: 0;
      overflow: hidden;
      border: 1px solid rgba(135, 151, 178, 0.2);
      border-radius: 1rem;
      color: var(--otziv-dark);
      background: linear-gradient(145deg, var(--otziv-white), rgba(248, 251, 255, 0.96));
      box-shadow: 0 0.7rem 1.7rem rgba(31, 44, 71, 0.065);
    }

    .totals-head {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 0.5rem;
      min-width: 0;
      padding: 0.75rem 0.75rem 0.55rem;
    }

    .totals-heading { flex: 1 1 12rem; min-width: 0; }
    .totals-heading h2 { margin: 0; font-size: 1rem; font-weight: 800; line-height: 1.25; overflow-wrap: anywhere; }
    .totals-heading p { margin: 0.12rem 0 0; color: var(--otziv-info); font-size: 0.76rem; line-height: 1.4; overflow-wrap: anywhere; }

    .totals-button {
      display: inline-flex;
      min-height: 2.75rem;
      align-items: center;
      justify-content: center;
      gap: 0.3rem;
      border: 1px solid rgba(135, 151, 178, 0.3);
      border-radius: 0.8rem;
      padding: 0 0.8rem;
      color: #315f97;
      background: var(--otziv-white);
      font: inherit;
      font-size: 0.8rem;
      font-weight: 800;
    }

    .totals-button:disabled { color: var(--otziv-info); }
    .totals-button .material-icons-sharp { font-size: 1.05rem; }

    .totals-stats {
      display: grid;
      grid-template-columns: repeat(2, minmax(0, 1fr));
      gap: 0.45rem;
      min-width: 0;
      padding: 0 0.75rem 0.75rem;
    }

    .totals-stats > :last-child:nth-child(odd) { grid-column: 1 / -1; }

    .totals-stat {
      --totals-accent: rgba(135, 151, 178, 0.45);
      display: grid;
      grid-template-columns: minmax(0, 1fr);
      align-content: start;
      justify-items: start;
      gap: 0.1rem;
      min-width: 0;
      min-height: 4.2rem;
      border: 1px solid rgba(135, 151, 178, 0.22);
      border-left: 4px solid var(--totals-accent);
      border-radius: 0.85rem;
      padding: 0.5rem 0.65rem;
      color: var(--otziv-dark);
      background: var(--otziv-white);
      font: inherit;
      text-align: left;
    }

    .totals-stat strong { font-size: 1.35rem; font-weight: 800; font-variant-numeric: tabular-nums; line-height: 1.15; }
    .totals-stat span { color: var(--otziv-info); font-size: 0.76rem; font-weight: 700; line-height: 1.3; overflow-wrap: anywhere; }
    .totals-stat small { color: var(--otziv-info); font-size: 0.7rem; line-height: 1.3; overflow-wrap: anywhere; }
    .totals-stat.tone-good { --totals-accent: #49a88c; }
    .totals-stat.tone-good strong { color: #267d68; }
    .totals-stat.tone-wait { --totals-accent: #d9a826; }
    .totals-stat.tone-wait strong { color: #87651d; }
    .totals-stat.tone-bad { --totals-accent: var(--otziv-danger); }
    .totals-stat.tone-bad strong,
    .totals-stat.tone-bad small { color: var(--otziv-danger); }

    .totals-month-row { display: flex; flex-wrap: wrap; gap: 0.45rem; padding: 0 0.75rem 0.65rem; }

    .totals-month {
      display: flex;
      flex: 1 1 12rem;
      min-width: min(100%, 12rem);
      min-height: 2.75rem;
      align-items: center;
      gap: 0.45rem;
      border: 1px solid rgba(135, 151, 178, 0.3);
      border-radius: 0.8rem;
      padding: 0 0.7rem;
      background: var(--otziv-white);
    }

    .totals-month span { flex: none; color: var(--otziv-info); font-size: 0.72rem; font-weight: 800; }

    .totals-month input {
      width: 100%;
      min-width: 0;
      min-height: 2.4rem;
      border: 0;
      padding: 0;
      color: var(--otziv-dark);
      background: transparent;
      font: inherit;
      font-size: 0.86rem;
      font-weight: 700;
      outline: none;
    }

    .totals-month-row .totals-button { flex: 1 1 7rem; }

    .totals-recipients { display: grid; min-width: 0; margin: 0; padding: 0; list-style: none; }

    .totals-recipient,
    .totals-total {
      display: grid;
      grid-template-columns: minmax(0, 1fr) auto;
      align-items: center;
      gap: 0.2rem 0.7rem;
      min-width: 0;
      padding: 0.55rem 0.75rem;
      border-top: 1px solid rgba(135, 151, 178, 0.18);
    }

    .totals-recipient-who { display: grid; grid-column: 1 / -1; gap: 0.08rem; min-width: 0; }
    .totals-recipient-who strong { font-size: 0.88rem; font-weight: 800; line-height: 1.3; overflow-wrap: anywhere; }
    .totals-recipient-who small { color: var(--otziv-info); font-size: 0.72rem; line-height: 1.35; overflow-wrap: anywhere; }
    .totals-recipient.unknown .totals-recipient-who strong { color: #87651d; }
    .totals-recipient-count { color: var(--otziv-info); font-size: 0.78rem; font-variant-numeric: tabular-nums; }
    .totals-recipient-sum { font-size: 0.9rem; font-weight: 800; font-variant-numeric: tabular-nums; text-align: right; white-space: nowrap; }
    .totals-total { background: rgba(135, 151, 178, 0.08); font-size: 0.84rem; font-weight: 800; }
    .totals-total > span:first-child { grid-column: 1 / -1; }
    .totals-total .totals-recipient-count { color: var(--otziv-dark); }

    .totals-empty { margin: 0; padding: 0.75rem; color: var(--otziv-info); font-size: 0.8rem; line-height: 1.4; }
    .totals-stats > .totals-empty { grid-column: 1 / -1; padding: 0.1rem 0; }

    .totals-error {
      margin: 0 0.75rem 0.65rem;
      border: 1px solid rgba(239, 52, 95, 0.24);
      border-radius: 0.8rem;
      padding: 0.55rem 0.65rem;
      color: var(--otziv-danger);
      background: rgba(239, 52, 95, 0.08);
      font-size: 0.78rem;
      line-height: 1.4;
      overflow-wrap: anywhere;
    }

    .pay-row:focus-visible,
    .totals-stat:focus-visible,
    .totals-button:focus-visible { outline: 2px solid var(--otziv-primary); outline-offset: 2px; }

    :host-context(body.otziv-dark-theme) .pay-row,
    :host-context(body.otziv-dark-theme) .totals-block,
    :host-context(body.otziv-dark-theme) .totals-stat,
    :host-context(body.otziv-dark-theme) .totals-button,
    :host-context(body.otziv-dark-theme) .totals-month {
      color: var(--otziv-dark);
      border-color: rgba(183, 198, 221, 0.2);
      background: var(--otziv-white);
      box-shadow: none;
    }

    :host-context(body.otziv-dark-theme) .pay-row { border-left-color: var(--pay-accent); }
    :host-context(body.otziv-dark-theme) .totals-stat { border-left-color: var(--totals-accent); }
    :host-context(body.otziv-dark-theme) .totals-button { color: #a2c5f2; }
    :host-context(body.otziv-dark-theme) .totals-total { background: rgba(183, 198, 221, 0.08); }
    :host-context(body.otziv-dark-theme) .pay-row-status,
    :host-context(body.otziv-dark-theme) .totals-stat.tone-wait strong,
    :host-context(body.otziv-dark-theme) .totals-recipient.unknown .totals-recipient-who strong { color: #e4c981; }
    :host-context(body.otziv-dark-theme) .pay-row-status.tone-paid,
    :host-context(body.otziv-dark-theme) .totals-stat.tone-good strong,
    :host-context(body.otziv-dark-theme) .receipt-line { color: #8fe0c2; }
    :host-context(body.otziv-dark-theme) .pay-row-status.tone-returned { color: #a2c5f2; }
    :host-context(body.otziv-dark-theme) .pay-row-status.tone-problem { color: #ff9db4; }
    :host-context(body.otziv-dark-theme) .pay-row-status.tone-quiet,
    :host-context(body.otziv-dark-theme) .receipt-line.receipt-quiet { color: var(--otziv-info); }

    @media (max-width: 360px) {
      .tbank-page {
        padding-inline: 0.48rem;
      }

      .mode-scroll,
      .status-scroll {
        grid-auto-columns: minmax(6.65rem, 1fr);
      }

      .payment-list {
        grid-auto-columns: var(--otziv-board-card-width, minmax(13.6rem, 72vw));
      }
    }
  `]
})
export class TbankPage implements OnInit, OnDestroy {
  @ViewChild(SpecialistPaymentReviewsComponent) private specialistReviews?: SpecialistPaymentReviewsComponent;
  @ViewChild(BankAttentionComponent) private bankAttention?: BankAttentionComponent;
  private readonly orderPaymentApi = inject(OrderPaymentApi);
  private readonly paymentAdministrationApi = inject(PaymentAdministrationApi);
  private readonly paymentConfigurationApi = inject(PaymentConfigurationApi);
  private readonly manualPaymentTasksApi = inject(ManualPaymentTasksApi);
  readonly statusOptions: StatusOption[] = [
    { key: 'all', label: 'Все', icon: 'apps', tone: 'blue' },
    { key: 'active', label: 'Активные', icon: 'bolt', tone: 'yellow' },
    { key: 'paid', label: 'Оплачены', icon: 'check_circle', tone: 'green' },
    { key: 'refunded', label: 'Возвраты', icon: 'assignment_return', tone: 'teal' },
    { key: 'failed', label: 'Ошибки', icon: 'error', tone: 'red' },
    { key: 'created', label: 'Созданы', icon: 'schedule', tone: 'gray' },
    { key: 'manual', label: 'Ручные', icon: 'phone_iphone', tone: 'yellow' }
  ];

  /** Payment tasks are retired from the screens; see MANUAL_PAYMENT_TASKS_UI. */
  readonly manualTasksUi = MANUAL_PAYMENT_TASKS_UI;
  readonly mode = signal<TbankMode>('inbox');
  readonly settingsMode = signal<TbankSettingsMode>('launch');
  /** The list of «Решить» as last read: undefined while it loads, null when it could not be read. */
  readonly attention = signal<BankAttention | null | undefined>(undefined);
  readonly attentionCount = computed(() => this.attention()?.items?.length ?? 0);
  /**
   * Manual payment checks the list of «Решить» shows. While it loads nothing is listed twice; when it could
   * not be read every open check stays visible in the block below it.
   */
  readonly coveredReviews = computed<CoveredReviews>(() => {
    const attention = this.attention();
    if (attention === undefined) return 'all';
    if (attention === null) return null;
    const covered = new Set<number>();
    for (const item of [...(attention.items ?? []), ...(attention.autoConfirming ?? [])]) {
      if (item.reviewId != null) covered.add(item.reviewId);
    }
    return covered;
  });
  /** The journal's own guards, handed to the cards of «Решить»: a card never offers what the journal refuses. */
  readonly attentionGuards: BankAttentionGuards = {
    // The owner's request is answered in Telegram; the app has no window for it, the card leads to the journal.
    canInspectOwnerApproval: () => false,
    canConfirmContractorSource: link => this.canConfirmContractorSource(link),
    canConfirmManual: link => this.canConfirmManual(link),
    canCloseManualAsUnpaid: link => this.canCloseManualAsUnpaid(link),
    review: reviewId => this.specialistOpenReviews().find(review => review.id === reviewId)
  };
  readonly links = signal<AdminPaymentLinkResponse[]>([]);
  /** The payment whose sheet is open. Kept as a row of its own, so the sheet survives the journal reload. */
  readonly selectedPayment = signal<AdminPaymentLinkResponse | null>(null);
  readonly specialistOpenReviews = signal<SpecialistPaymentReview[]>([]);
  readonly status = signal<TbankPaymentStatus | null>(null);
  readonly profiles = signal<PaymentProfileResponse[]>([]);
  readonly managerProfiles = signal<ManagerPaymentProfileResponse[]>([]);
  readonly manualTasks = signal<ManualPaymentTaskResponse[]>([]);
  readonly visibleManualTasks = computed(() => manualPaymentTaskWorklist(this.manualTasks()));
  readonly editingTaskId = signal<number | null>(null);
  readonly recipientSummaryMonth = signal(currentMonthInput());
  readonly recipientMonthlySummary = signal<ManualPaymentRecipientMonthlySummaryResponse | null>(null);
  readonly recipientSummaryError = signal<string | null>(null);
  private readonly adminTaskOperationKey = new MobileManualPaymentTaskOperationKeyDraft();
  readonly profileAssignments = signal<Record<number, number | null>>({});
  readonly profilePolicies = signal<Record<number, ProfilePolicyDraft>>({});
  readonly profileAssignmentsDirty = signal(false);
  readonly profilePoliciesDirty = signal(false);
  readonly formFieldFocused = signal(false);
  readonly runtimeSettings = signal<TbankRuntimeSettings | null>(null);
  private readonly bootstrapLoading = signal(false);
  readonly journalLoading = signal(false);
  readonly loading = computed(() => this.bootstrapLoading() || this.journalLoading());
  readonly journalError = signal<string | null>(null);
  private readonly pageReads = new EditorSession();
  private pageVisible = true;
  private destroyed = false;
  readonly error = signal<string | null>(null);
  readonly mutatingId = signal<number | null>(null);
  readonly paymentAuditLink = signal<AdminPaymentLinkResponse | null>(null);
  readonly paymentAuditAction = signal<'contractor' | 'unpaid' | null>(null);
  readonly paymentAuditAmount = signal('');
  readonly paymentAuditNote = signal('');
  readonly paymentAuditEffectiveAt = signal('');
  readonly paymentAuditStatementChecked = signal(false);
  readonly paymentAuditError = signal<string | null>(null);
  readonly validReceiptEffectiveAt = validReceiptEffectiveAt;
  readonly confirmedTotalKopecks = confirmedTotalKopecks;
  readonly mutatingTaskId = signal<number | null>(null);
  readonly savingProfiles = signal(false);
  readonly savingProfilePolicies = signal(false);
  readonly savingManualTask = signal(false);
  readonly savingRuntimeSettings = signal(false);
  readonly loadingRecipientSummary = signal(false);
  private recipientSummaryLoadEpoch = 0;
  readonly savingRoutingSettings = computed(() => this.savingProfiles() || this.savingProfilePolicies());
  readonly copied = signal<string | null>(null);
  readonly search = signal('');
  readonly statusFilter = signal<PaymentStatusFilter>('all');
  readonly paymentSource = signal<PaymentLinkListSource>('LIVE');
  readonly paymentTotalElements = signal(0);
  readonly paymentTotalPages = signal(0);
  readonly paymentSummary = signal<AdminPaymentLinkSummaryResponse | null>(null);
  /** The last summary read with «Все»: its per-filter counts label the other chips. */
  private readonly overviewSummary = signal<{ key: string; summary: AdminPaymentLinkSummaryResponse } | null>(null);
  readonly dateFrom = signal('');
  readonly dateTo = signal('');
  readonly dateSheetOpen = signal(false);
  readonly draftDateFrom = signal('');
  readonly draftDateTo = signal('');
  readonly pageIndex = signal(0);
  readonly sortDirection = signal<'asc' | 'desc'>('desc');
  readonly adminTaskManagerId = signal<number | null>(null);
  readonly adminTaskPaymentType = signal<ManualPaymentType>('MOBILE_BANK');
  readonly adminTaskPhone = signal('');
  readonly adminTaskRecipient = signal(DEFAULT_MANUAL_RECIPIENT_NAME);
  readonly adminTaskPaymentUrl = signal(DEFAULT_MANUAL_PAYMENT_URL);
  readonly adminTaskPaymentButtonLabel = signal(DEFAULT_MANUAL_PAYMENT_BUTTON_LABEL);
  readonly adminTaskAmountRubles = signal('');
  readonly adminTaskComment = signal('');
  readonly adminTaskAccountingTargets = signal<ManualPaymentTaskAccountingTargetOption[]>([]);
  readonly adminTaskAccountingTargetKey = signal('');
  readonly adminTaskAccountingTargetAcknowledged = signal(false);
  readonly adminTaskAccountingTargetsLoading = signal(false);
  readonly adminTaskAccountingTargetError = signal<string | null>(null);
  readonly editTaskPaymentType = signal<ManualPaymentType>('MOBILE_BANK');
  readonly editTaskPhone = signal('');
  readonly editTaskRecipient = signal(DEFAULT_MANUAL_RECIPIENT_NAME);
  readonly editTaskPaymentUrl = signal(DEFAULT_MANUAL_PAYMENT_URL);
  readonly editTaskPaymentButtonLabel = signal(DEFAULT_MANUAL_PAYMENT_BUTTON_LABEL);
  readonly editTaskAmountRubles = signal('');
  readonly editTaskComment = signal('');
  readonly editTaskAccountingTargets = signal<ManualPaymentTaskAccountingTargetOption[]>([]);
  readonly editTaskAccountingTargetKey = signal('');
  readonly editTaskAccountingTargetAcknowledged = signal(false);
  readonly editTaskAccountingTargetsLoading = signal(false);
  readonly editTaskAccountingTargetError = signal<string | null>(null);
  private adminTaskAccountingPreviewEpoch = 0;
  private editTaskAccountingPreviewEpoch = 0;
  private manualTaskEditEpoch = 0;
  readonly modeItems = computed<MobileStatusItem[]>(() => [
    {
      key: 'inbox',
      title: 'решить',
      value: this.attention() === undefined ? '·' : this.attentionCount(),
      icon: 'task_alt',
      tone: this.attentionCount() ? 'red' : 'green'
    },
    {
      key: 'payments',
      title: 'платежи',
      value: `${this.links().length}/${this.paymentTotalElements() || this.links().length}`,
      icon: 'receipt_long',
      tone: 'blue'
    },
    {
      key: 'totals',
      title: 'итоги',
      value: this.totalsSummary()?.paid ?? '·',
      icon: 'insights',
      tone: 'teal'
    },
    {
      key: 'settings',
      title: 'настройки',
      value: this.activeRuntimeMode() === 'TEST' ? 'тест' : 'боевой',
      icon: 'tune',
      tone: this.activeRuntimeMode() === 'TEST' ? 'yellow' : 'green'
    }
  ]);
  readonly settingsItems = computed<MobileStatusItem[]>(() => {
    const items: MobileStatusItem[] = [
      {
        key: 'launch',
        title: 'запуск',
        value: this.activeRuntimeMode() === 'TEST' ? 'тест' : 'боевой',
        icon: 'rocket_launch',
        tone: this.activeRuntimeMode() === 'TEST' ? 'yellow' : 'green'
      },
      { key: 'profiles', title: 'профили', value: this.profiles().length, icon: 'storefront', tone: 'green' },
      { key: 'managers', title: 'менеджеры', value: this.managerProfiles().length, icon: 'manage_accounts', tone: 'yellow' }
    ];
    if (this.manualTasksUi) {
      items.splice(1, 0, {
        key: 'tasks', title: 'задания', value: this.activeManualTaskCount(), icon: 'playlist_add_check', tone: 'yellow'
      });
    }
    return items;
  });
  /**
   * «Итоги» count every status: the journal answer read with «Все» for the search, dates and source that are
   * selected now. A status filter of «Платежи» does not change them; an answer for other filters is not shown.
   */
  private readonly totalsSummary = computed(() => {
    const overview = this.overviewSummary();
    return overview && overview.key === this.journalOverviewKey() ? overview.summary : null;
  });
  readonly nowStats = computed(() => bankNowStats(this.totalsSummary()));
  readonly totalsScope = computed(() =>
    bankTotalsScope(this.paymentSource(), this.search(), this.dateFrom(), this.dateTo()));
  /** The figures cover a part of the journal only: a search or dates are set in «Платежи». */
  readonly totalsNarrowed = computed(() =>
    Boolean(this.search().trim()) || Boolean(this.dateFrom()) || Boolean(this.dateTo()));
  readonly totalsLoading = signal(false);
  private totalsOverviewEpoch = 0;
  readonly recipientMonthLabel = computed(() =>
    bankMonthLabel(this.recipientMonthlySummary()?.month ?? this.recipientSummaryMonth()));
  readonly paymentStatusItems = computed<MobileStatusItem[]>(() =>
    this.statusOptions.map((option) => ({
      key: option.key,
      title: option.label,
      value: this.statusTotal(option.key),
      icon: option.icon,
      tone: option.tone
    }))
  );

  readonly paymentSourceItems = computed<MobileStatusItem[]>(() => [
    {
      key: 'LIVE',
      title: 'активные',
      value: this.paymentSource() === 'LIVE' ? this.paymentTotalElements() : '',
      icon: 'bolt',
      tone: 'green'
    },
    {
      key: 'ARCHIVE',
      title: 'архив',
      value: this.paymentSource() === 'ARCHIVE' ? this.paymentTotalElements() : '',
      icon: 'archive',
      tone: 'teal'
    }
  ]);

  // Filtering and ordering apply to the complete server journal before paging.
  readonly filteredLinks = computed(() => this.links());

  readonly totalPages = computed(() => Math.max(1, this.paymentTotalPages() || 1));

  readonly pageLinks = computed(() => {
    return this.filteredLinks();
  });

  readonly hasFilters = computed(() => Boolean(
    this.search().trim()
      || this.statusFilter() !== 'all'
      || this.paymentSource() !== 'LIVE'
      || this.dateFrom()
      || this.dateTo()
  ));

  readonly hasDateFilter = computed(() => Boolean(this.dateFrom() || this.dateTo()));

  readonly recipientSummaryItems = computed(() => this.recipientMonthlySummary()?.items ?? []);

  readonly activeManualTaskCount = computed(() => {
    return this.manualTasks().filter((task) => task.status === 'ACTIVE').length;
  });
  readonly selectedAdminTaskAccountingTarget = computed(() => mobileManualTaskSelectedTarget(
    this.adminTaskAccountingTargets(), this.adminTaskAccountingTargetKey()
  ));
  readonly selectedEditTaskAccountingTarget = computed(() => mobileManualTaskSelectedTarget(
    this.editTaskAccountingTargets(), this.editTaskAccountingTargetKey()
  ));
  readonly manualTaskTargetEffect = mobileManualTaskTargetEffect;

  readonly canCreateManualTask = computed(() => {
    const hasTarget = this.adminTaskPaymentType() === 'EXTERNAL_LINK'
      ? Boolean(this.adminTaskPaymentUrl().trim()) && Boolean(this.adminTaskRecipient().trim())
      : Boolean(this.adminTaskPhone().trim()) && Boolean(this.adminTaskRecipient().trim());
    return !this.savingManualTask()
      && this.adminTaskManagerId() != null
      && hasTarget
      && this.adminTaskTargetKopecks() > 0
      && !this.adminTaskAccountingTargetsLoading()
      && mobileManualTaskTargetValid(
        this.selectedAdminTaskAccountingTarget(), this.adminTaskAccountingTargetAcknowledged()
      );
  });

  readonly tbankReadyForClientPayments = computed(() => {
    const settings = this.runtimeSettings();
    return Boolean(settings?.tbankEnabled
      && settings.paymentLinksEnabled
      && settings.managerUiEnabled);
  });

  readonly hasUnsavedTbankChanges = computed(() => this.profileAssignmentsDirty() || this.profilePoliciesDirty());
  readonly refreshDisabled = computed(() => this.hasUnsavedTbankChanges() || this.formFieldFocused());

  readonly activeRuntimeMode = computed<TbankRuntimeMode>(() => {
    return this.runtimeSettings()?.runtimeMode ?? this.status()?.runtimeMode ?? (this.status()?.testMode ? 'TEST' : 'LIVE');
  });

  readonly paymentPageModeDescription = computed(() => {
    switch (this.runtimeSettings()?.paymentPageMode ?? 'SBP_PRIMARY') {
      case 'BANK_PRIMARY':
        return 'Сначала форма банка, СБП запасным способом.';
      case 'SBP_ONLY':
        return 'Только кнопка СБП, форма банка скрыта.';
      case 'BANK_ONLY':
        return 'Только форма банка: карта, T-Pay и способы банка.';
      default:
        return 'Сначала СБП, форма банка запасным способом.';
    }
  });

  readonly fastBankMethodDescription = computed(() => {
    const settings = this.runtimeSettings();
    if (!settings) {
      return 'Настройки загружаются.';
    }
    const methods = [
      settings.tpayEnabled ? 'T-Pay' : '',
      settings.sberpayEnabled ? 'SberPay' : '',
      settings.mirpayEnabled ? 'Mir Pay' : ''
    ].filter(Boolean);
    return methods.length ? `Показываем: ${methods.join(', ')}.` : 'Быстрые методы выключены, остается карта.';
  });

  readonly launchStateTitle = computed(() => {
    const settings = this.runtimeSettings();
    if (!settings) {
      return 'Настройки загружаются';
    }
    if (settings.runtimeMode === 'TEST') {
      return 'Тестовый контур';
    }
    if (!isBankPaymentInstructionSource(settings.paymentInstructionSource)) {
      return 'Боевой терминал, клиенты на Альфа';
    }
    if (!settings.applyConfirmedPayments) {
      return 'Банк клиентам, заказы вручную';
    }
    return 'Банк полностью включен';
  });

  readonly launchStateDescription = computed(() => {
    const settings = this.runtimeSettings();
    if (!settings) {
      return 'Получаю состояние из backend.';
    }
    if (settings.runtimeMode === 'TEST') {
      return 'Можно проверять ссылки и возвраты. Клиентам остаются старые счета.';
    }
    if (!isBankPaymentInstructionSource(settings.paymentInstructionSource)) {
      return 'Терминалы готовы для ручных тестов, но автоответчик отправляет старый текст.';
    }
    if (!settings.applyConfirmedPayments) {
      return 'Клиенты получают банковские ссылки, подтвержденные платежи попадают в журнал.';
    }
    return 'Webhook CONFIRMED переводит заказ в оплату и сохраняет e-mail плательщика.';
  });

  readonly dateFilterLabel = computed(() => {
    const from = this.dateFrom();
    const to = this.dateTo();
    if (from && to) {
      return `${this.dateInputLabel(from)} - ${this.dateInputLabel(to)}`;
    }
    if (from) {
      return `с ${this.dateInputLabel(from)}`;
    }
    if (to) {
      return `по ${this.dateInputLabel(to)}`;
    }
    return 'не выбран';
  });

  constructor(private readonly confirm: MobileConfirmService,
    private readonly externalLink: MobileExternalLinkService,
    private readonly manualCardPaymentFlow: MobileManualCardPaymentFlowService
  ) { this.pageReads.open(1); }

  ngOnInit(): void {
    void this.load();
  }

  ionViewWillEnter(): void {
    if (this.pageVisible || this.destroyed) return;
    this.pageVisible = true;
    this.pageReads.open(1);
    if (this.hasUnsavedTbankChanges()) void this.loadPaymentLinks();
    else void this.load();
  }

  ionViewWillLeave(): void {
    this.pageVisible = false;
    this.pageReads.close();
    this.recipientSummaryLoadEpoch += 1;
    this.bootstrapLoading.set(false);
    this.journalLoading.set(false);
    this.loadingRecipientSummary.set(false);
  }

  ngOnDestroy(): void {
    this.destroyed = true;
    this.ionViewWillLeave();
  }

  async refresh(event: RefresherCustomEvent): Promise<void> {
    if (this.refreshDisabled()) {
      event.target.complete();
      return;
    }
    await this.load();
    event.target.complete();
  }

  async load(): Promise<void> {
    if (!this.pageVisible || this.destroyed) return;
    this.specialistReviews?.load();
    this.bankAttention?.load();
    const ticket = this.pageReads.beginRead('bootstrap');
    if (!ticket) return;
    this.bootstrapLoading.set(true);
    this.error.set(null);
    void this.loadRecipientMonthlySummary();
    const journal = this.loadPaymentLinks();
    try {
      const state = await this.pageReads.read(ticket, forkJoin({
        status: this.orderPaymentApi.getTbankStatus(),
        profiles: this.paymentConfigurationApi.getAdminTbankPaymentProfiles(),
        // Payment tasks are retired from the screens (MANUAL_PAYMENT_TASKS_UI): their list is not read.
        manualTasks: this.manualTasksUi ? this.manualPaymentTasksApi.getAdminManualPaymentTasks() : of([]),
        runtimeSettings: this.paymentConfigurationApi.getAdminTbankRuntimeSettings()
      }));
      if (!state || !this.pageReads.accepts(ticket)) return;
      const { status, profiles, manualTasks, runtimeSettings } = state;
      this.status.set(status);
      this.manualTasks.set(manualTasks ?? []);
      this.runtimeSettings.set(runtimeSettings);
      this.applyProfilesState(profiles.profiles, profiles.managers);
    } catch (error) {
      if (this.pageReads.accepts(ticket)) this.error.set(this.errorMessage(error, 'Не удалось загрузить раздел банка.'));
    } finally {
      if (this.pageReads.accepts(ticket)) this.bootstrapLoading.set(false);
    }
    await journal;
  }

  onSpecialistPaymentChanged(): void {
    this.bankAttention?.load();
    void this.loadPaymentLinks();
    void this.loadRecipientMonthlySummary();
  }

  onAttentionLoaded(attention: BankAttention | null): void {
    this.attention.set(attention);
  }

  /** A button of a «Решить» card: opens the very window (or runs the very action) the journal row has. */
  onAttentionAction(event: BankAttentionActionEvent): void {
    const { item, key } = event;
    const link = item.link ?? null;
    switch (key) {
      case 'journal':
        if (item.orderId) this.showOrderInJournal(item.orderId);
        return;
      case 'contractorAudit':
        if (link) this.openContractorAudit(link);
        return;
      case 'confirmManual':
        if (link) void this.confirmManual(link);
        return;
      case 'closeUnpaid':
        if (link) this.openUnpaidAudit(link);
        return;
      case 'ownerApproval':
        // No window for the owner's request in the app; the guard never offers this button.
        return;
      default: {
        const review = item.reviewId == null ? undefined : this.attentionGuards.review(item.reviewId);
        const reviews = this.specialistReviews;
        if (!review || !reviews) return;
        if (key === 'reviewReceived') reviews.open(review, 'received', bankAttentionHeadline(item));
        else if (key === 'reviewAbsent') reviews.open(review, 'absent', bankAttentionHeadline(item));
        else if (key === 'reviewReconcile') void reviews.reconcile(review);
        else if (key === 'reviewRetry') void reviews.retry(review);
      }
    }
  }

  setMode(mode: TbankMode): void {
    if (mode === this.mode()) return;
    // The sheet belongs to the journal: it does not follow the user to another section.
    this.selectedPayment.set(null);
    this.mode.set(mode);
    if (mode === 'totals') void this.loadTotalsOverview();
  }

  selectModeItem(mode: string): void {
    this.setMode(mode as TbankMode);
  }

  selectSettingsItem(mode: string): void {
    this.settingsMode.set(mode as TbankSettingsMode);
  }

  /** A row of the journal opens the sheet of its payment. */
  openPayment(link: AdminPaymentLinkResponse): void {
    this.selectedPayment.set(link);
  }

  closePayment(): void {
    this.selectedPayment.set(null);
  }

  /** A figure of «Итоги» opens its payments in the journal. */
  openJournalWithStatus(filter: BankNowStatFilter): void {
    // The section first: a filter set while «Итоги» are open would read their figures once more for nothing.
    this.setMode('payments');
    this.setStatusFilter(filter);
  }

  setRecipientSummaryMonth(value: string): void {
    const month = value || currentMonthInput();
    if (month === this.recipientSummaryMonth()) {
      return;
    }
    this.recipientSummaryMonth.set(month);
    void this.loadRecipientMonthlySummary();
  }

  setSearch(value: string): void {
    this.search.set(value ?? '');
    this.resetPageAndLoad();
  }

  /** «Требует решения» → the live journal filtered by the order. */
  showOrderInJournal(orderId: number): void {
    if (!orderId) return;
    this.paymentSource.set('LIVE');
    this.statusFilter.set('all');
    this.dateFrom.set('');
    this.dateTo.set('');
    this.setMode('payments');
    this.setSearch(String(orderId));
  }

  submitSearch(): void { this.resetPageAndLoad(); }

  setStatusFilter(value: PaymentStatusFilter): void {
    this.statusFilter.set(value);
    this.resetPageAndLoad();
  }

  selectPaymentStatus(value: string): void {
    this.setStatusFilter(value as PaymentStatusFilter);
  }

  selectPaymentSource(value: string): void {
    this.paymentSource.set(value === 'ARCHIVE' ? 'ARCHIVE' : 'LIVE');
    this.resetPageAndLoad();
  }

  openDateSheet(): void {
    this.draftDateFrom.set(this.dateFrom());
    this.draftDateTo.set(this.dateTo());
    this.dateSheetOpen.set(true);
  }

  closeDateSheet(): void {
    this.dateSheetOpen.set(false);
  }

  setDraftDateFrom(value: string): void {
    this.draftDateFrom.set(value ?? '');
  }

  setDraftDateTo(value: string): void {
    this.draftDateTo.set(value ?? '');
  }

  clearDateSheet(): void {
    this.draftDateFrom.set('');
    this.draftDateTo.set('');
  }

  applyDateSheet(): void {
    this.dateFrom.set(this.draftDateFrom());
    this.dateTo.set(this.draftDateTo());
    this.closeDateSheet();
    this.resetPageAndLoad();
  }

  resetFilters(): void {
    this.search.set('');
    this.statusFilter.set('all');
    this.paymentSource.set('LIVE');
    this.dateFrom.set('');
    this.dateTo.set('');
    this.resetPageAndLoad();
  }

  resetPage(): void {
    this.pageIndex.set(0);
  }

  previousPage(): void {
    this.pageIndex.update((page) => Math.max(0, page - 1));
    void this.loadPaymentLinks();
  }

  nextPage(): void {
    this.pageIndex.update((page) => Math.min(this.totalPages() - 1, page + 1));
    void this.loadPaymentLinks();
  }

  toggleSort(): void {
    this.sortDirection.update((direction) => direction === 'desc' ? 'asc' : 'desc');
    this.resetPageAndLoad();
  }

  async setRuntimeMode(mode: TbankRuntimeMode): Promise<void> {
    const current = this.runtimeSettings();
    if (!current || this.savingRuntimeSettings() || current.runtimeMode === mode) {
      return;
    }
    if (mode === 'LIVE') {
      const confirmed = await this.confirm.confirm({
        title: 'Боевой контур',
        message: 'Переключить банк на рабочие терминалы? Клиентам банковские ссылки не уйдут, пока источник счетов остается «Альфа / текст».',
        confirmText: 'Включить'
      });
      if (!confirmed) {
        return;
      }
    }
    const patch: UpdateTbankRuntimeSettingsRequest = { runtimeMode: mode };
    if (mode === 'TEST') {
      patch.paymentInstructionSource = 'MANAGER_TEXT';
      patch.applyConfirmedPayments = false;
    }
    await this.saveRuntimeSettings(patch);
  }

  usesBankPaymentInstructionSource(source?: string | null): boolean {
    return isBankPaymentInstructionSource(source);
  }

  async setPaymentInstructionSource(source: PaymentInstructionSource): Promise<void> {
    const current = this.runtimeSettings();
    if (!current || this.savingRuntimeSettings()
      || current.paymentInstructionSource === source
      || (isBankPaymentInstructionSource(current.paymentInstructionSource) && isBankPaymentInstructionSource(source))) {
      return;
    }
    if (isBankPaymentInstructionSource(source)) {
      if (current.runtimeMode !== 'LIVE') {
        this.error.set('Сначала включите боевой контур.');
        return;
      }
      if (!this.tbankReadyForClientPayments()) {
        this.error.set('Банковские платежи еще не готовы: проверьте API, ссылки, UI менеджера и платежные профили.');
        return;
      }
      const confirmed = await this.confirm.confirm({
        title: 'Банк клиентам',
        message: 'Отправлять клиентам банковские ссылки вместо старого текста/Альфа?',
        confirmText: 'Переключить'
      });
      if (!confirmed) {
        return;
      }
    }
    await this.saveRuntimeSettings({ paymentInstructionSource: source });
  }

  async setApplyConfirmedPayments(enabled: boolean): Promise<void> {
    const current = this.runtimeSettings();
    if (!current || this.savingRuntimeSettings() || current.applyConfirmedPayments === enabled) {
      return;
    }
    if (enabled) {
      if (current.runtimeMode !== 'LIVE') {
        this.error.set('В тестовом режиме нельзя автоматически оплачивать заказы.');
        return;
      }
      const confirmed = await this.confirm.confirm({
        title: 'Автооплата заказов',
        message: 'После webhook CONFIRMED заказ будет переходить в оплату автоматически.',
        confirmText: 'Включить'
      });
      if (!confirmed) {
        return;
      }
    }
    await this.saveRuntimeSettings({ applyConfirmedPayments: enabled });
  }

  async setPaymentPageMode(mode: TbankPaymentPageMode): Promise<void> {
    const current = this.runtimeSettings();
    if (!current || this.savingRuntimeSettings() || current.paymentPageMode === mode) {
      return;
    }
    await this.saveRuntimeSettings({ paymentPageMode: mode });
  }

  async setCoreSwitch(
    field: 'tbankEnabled' | 'paymentLinksEnabled' | 'managerUiEnabled',
    enabled: boolean
  ): Promise<void> {
    const current = this.runtimeSettings();
    if (!current || this.savingRuntimeSettings() || current[field] === enabled) {
      return;
    }
    const patch: UpdateTbankRuntimeSettingsRequest = {};
    patch[field] = enabled;
    await this.saveRuntimeSettings(patch);
  }

  async setFastBankMethodSwitch(
    field: 'tpayEnabled' | 'sberpayEnabled' | 'mirpayEnabled',
    enabled: boolean
  ): Promise<void> {
    const current = this.runtimeSettings();
    if (!current || this.savingRuntimeSettings() || current[field] === enabled) {
      return;
    }
    const patch: UpdateTbankRuntimeSettingsRequest = {};
    patch[field] = enabled;
    await this.saveRuntimeSettings(patch);
  }

  setManagerProfile(managerId: number, value: string | number | null): void {
    const profileId = Number(value);
    this.profileAssignments.update((assignments) => ({
      ...assignments,
      [managerId]: Number.isFinite(profileId) && profileId > 0 ? profileId : null
    }));
    this.profileAssignmentsDirty.set(true);
  }

  setFormFieldFocused(focused: boolean): void {
    this.formFieldFocused.set(focused);
  }

  selectedProfileId(manager: ManagerPaymentProfileResponse): number | null {
    return this.profileAssignments()[manager.managerId] ?? manager.paymentProfileId ?? null;
  }

  profilePolicy(profileId: number): ProfilePolicyDraft {
    return this.policyDraft(profileId);
  }

  profilePolicyLabel(profile: PaymentProfileResponse): string {
    const draft = this.policyDraft(profile.id);
    if (draft.paymentPolicy !== 'MANUAL_UNTIL_LIMIT_THEN_TBANK') {
      return 'Только банк';
    }
    return draft.manualPaymentType === 'EXTERNAL_LINK' ? 'Ссылка до лимита' : 'Телефон до лимита';
  }

  paymentProviderLabel(provider?: string | null): string {
    switch ((provider ?? '').trim().toUpperCase()) {
      case 'TOCHKA':
        return 'Точка';
      case 'T_BANK':
      case 'TBANK':
        return 'Т-Банк';
      default:
        return provider?.trim() || 'Банк';
    }
  }

  profileManualUsagePercent(profile: PaymentProfileResponse): number {
    const limit = this.profileManualLimitKopecks(profile);
    if (!limit) {
      return 0;
    }
    return Math.min(100, Math.round((profile.manualMonthlyUsedKopecks / limit) * 100));
  }

  profileManualLimitKopecks(profile: PaymentProfileResponse): number {
    return this.manualLimitKopecksFromDraft(this.policyDraft(profile.id).manualMonthlyLimitRubles);
  }

  setProfilePolicy(profileId: number, value: PaymentPolicy): void {
    this.updateProfilePolicyDraft(profileId, { paymentPolicy: value });
  }

  setProfileManualPaymentType(profileId: number, value: ManualPaymentType): void {
    const patch: Partial<ProfilePolicyDraft> = { manualPaymentType: value };
    if (!this.policyDraft(profileId).manualRecipientName.trim()) {
      patch.manualRecipientName = DEFAULT_MANUAL_RECIPIENT_NAME;
    }
    this.updateProfilePolicyDraft(profileId, patch);
  }

  setProfileManualPhone(profileId: number, value: string): void {
    this.updateProfilePolicyDraft(profileId, { manualPhone: value ?? '' });
  }

  setProfileManualRecipient(profileId: number, value: string): void {
    this.updateProfilePolicyDraft(profileId, { manualRecipientName: value ?? '' });
  }

  setProfileManualPaymentUrl(profileId: number, value: string): void {
    this.updateProfilePolicyDraft(profileId, { manualPaymentUrl: value ?? '' });
  }

  setProfileManualPaymentButtonLabel(profileId: number, value: string): void {
    this.updateProfilePolicyDraft(profileId, { manualPaymentButtonLabel: value ?? '' });
  }

  setProfileManualComment(profileId: number, value: string): void {
    this.updateProfilePolicyDraft(profileId, { manualComment: value ?? '' });
  }

  setProfileManualLimit(profileId: number, value: string | number | null): void {
    this.updateProfilePolicyDraft(profileId, {
      manualMonthlyLimitRubles: value == null ? '' : String(value)
    });
  }

  setAdminTaskManagerId(value: number | string | null): void {
    const id = value == null || value === '' ? NaN : Number(value);
    this.adminTaskManagerId.set(Number.isFinite(id) && id > 0 ? id : null);
    void this.loadAdminTaskAccountingTargets();
  }

  setAdminTaskPaymentType(value: ManualPaymentType): void {
    this.adminTaskPaymentType.set(value);
    if (!this.adminTaskRecipient().trim()) {
      this.adminTaskRecipient.set(DEFAULT_MANUAL_RECIPIENT_NAME);
    }
  }

  setAdminTaskPhone(value: string | null): void {
    this.adminTaskPhone.set(value ?? '');
  }

  setAdminTaskRecipient(value: string | null): void {
    this.adminTaskRecipient.set(value ?? '');
  }

  setAdminTaskPaymentUrl(value: string | null): void {
    this.adminTaskPaymentUrl.set(value ?? '');
  }

  setAdminTaskPaymentButtonLabel(value: string | null): void {
    this.adminTaskPaymentButtonLabel.set(value ?? '');
  }

  setAdminTaskAmountRubles(value: string | number | null): void {
    this.adminTaskAmountRubles.set(value == null ? '' : String(value));
    void this.loadAdminTaskAccountingTargets();
  }

  setAdminTaskAccountingTarget(value: string | null): void {
    this.adminTaskAccountingTargetKey.set(value?.trim() ?? '');
    this.adminTaskAccountingTargetAcknowledged.set(false);
  }

  setAdminTaskAccountingTargetAcknowledged(value: boolean): void {
    this.adminTaskAccountingTargetAcknowledged.set(Boolean(value));
  }

  setAdminTaskComment(value: string | null): void {
    this.adminTaskComment.set(value ?? '');
  }

  async createManualTask(): Promise<void> {
    if (!this.canCreateManualTask()) {
      return;
    }
    const accountingTarget = this.selectedAdminTaskAccountingTarget();
    if (!accountingTarget) {
      return;
    }

    this.savingManualTask.set(true);
    this.error.set(null);
    try {
      const task = await firstValueFrom(this.manualPaymentTasksApi.createAdminManualPaymentTask({
        operationKey: this.adminTaskOperationKey.current(),
        managerId: this.adminTaskManagerId(),
        manualPaymentType: this.adminTaskPaymentType(),
        manualPhone: this.adminTaskPhone().trim(),
        manualRecipientName: this.adminTaskRecipient().trim() || DEFAULT_MANUAL_RECIPIENT_NAME,
        manualPaymentUrl: this.adminTaskPaymentUrl().trim(),
        manualPaymentButtonLabel: this.adminTaskPaymentButtonLabel().trim() || DEFAULT_MANUAL_PAYMENT_BUTTON_LABEL,
        targetAmountKopecks: this.adminTaskTargetKopecks(),
        comment: this.adminTaskComment().trim() || null,
        accountingTargetKind: accountingTarget.kind,
        accountingTargetProfileId: accountingTarget.profileId ?? null,
        accountingTargetOverrunAcknowledged: this.adminTaskAccountingTargetAcknowledged()
      }));
      this.manualTasks.update((tasks) => [task, ...tasks.filter((item) => item.id !== task.id)]);
      this.startNewAdminTaskDraft();
    } catch (error) {
      this.error.set(this.errorMessage(error, 'Не удалось создать ручное задание.'));
    } finally {
      this.savingManualTask.set(false);
    }
  }

  resetAdminTaskDraft(): void {
    if (!this.savingManualTask()) {
      this.startNewAdminTaskDraft();
    }
  }

  async saveProfilePolicies(): Promise<void> {
    if (this.savingProfilePolicies()) {
      return;
    }
    this.savingProfilePolicies.set(true);
    this.error.set(null);
    try {
      const state = await firstValueFrom(this.paymentConfigurationApi.updateAdminPaymentProfilePolicies(this.profilePolicyRequest()));
      this.applyProfilesState(state.profiles, state.managers);
    } catch (error) {
      this.error.set(this.errorMessage(error, 'Не удалось сохранить политики оплаты.'));
    } finally {
      this.savingProfilePolicies.set(false);
    }
  }

  async saveRoutingSettings(): Promise<void> {
    if (this.savingRoutingSettings()) {
      return;
    }
    const assignments: ManagerPaymentProfileAssignmentRequest[] = this.managerProfiles().map((manager) => ({
      managerId: manager.managerId,
      paymentProfileId: this.selectedProfileId(manager)
    }));
    this.savingProfilePolicies.set(true);
    this.savingProfiles.set(true);
    this.error.set(null);
    let policiesCommitted = false;
    try {
      await firstValueFrom(this.paymentConfigurationApi.updateAdminPaymentProfilePolicies(this.profilePolicyRequest()));
      policiesCommitted = true;
      const state = await firstValueFrom(this.paymentConfigurationApi.updateAdminTbankPaymentProfileAssignments(assignments));
      this.applyProfilesState(state.profiles, state.managers);
    } catch (error) {
      if (policiesCommitted) {
        const message = `Политики оплаты сохранены, но назначения менеджеров не применены: ${this.errorMessage(error, 'ошибка назначения профилей')}`;
        this.error.set(message);
        const reloaded = await this.loadProfilesOnly();
        if (!reloaded) {
          this.error.set(`${message}. Не удалось перечитать актуальное состояние; обновите страницу.`);
        }
      } else {
        this.error.set(this.errorMessage(error, 'Не удалось сохранить маршрутизацию оплат.'));
      }
    } finally {
      this.savingProfilePolicies.set(false);
      this.savingProfiles.set(false);
    }
  }

  async cancel(link: AdminPaymentLinkResponse): Promise<void> {
    if (!link.refundable || this.mutatingId()) {
      return;
    }

    const confirmed = await this.confirm.confirm({
      title: 'Возврат платежа',
      message: `Вернуть банковский платеж ${link.tbankPaymentId || link.id} на сумму ${this.money(link.amount)}?`,
      confirmText: 'Вернуть',
      danger: true
    });
    if (!confirmed) {
      return;
    }

    this.mutatingId.set(link.id);
    this.error.set(null);
    try {
      const updated = await firstValueFrom(this.paymentAdministrationApi.cancelAdminTbankPaymentLink(link.id));
      this.replaceLink(updated);
      void this.loadPaymentLinks();
    } catch (error) {
      this.error.set(this.errorMessage(error, 'Не удалось выполнить возврат.'));
    } finally {
      this.mutatingId.set(null);
    }
  }

  async confirmManual(link: AdminPaymentLinkResponse): Promise<void> {
    if (!this.canConfirmManual(link) || this.mutatingId()) {
      return;
    }
    const confirmed = await this.confirm.confirm({
      title: 'Подтвердить перевод',
      message: `Подтвердить ручную оплату по заказу №${link.orderId ?? '-'} на сумму ${this.money(link.amount)}?`,
      confirmText: 'Подтвердить'
    });
    if (!confirmed) {
      return;
    }

    this.mutatingId.set(link.id);
    this.error.set(null);
    try {
      const updated = await firstValueFrom(this.paymentAdministrationApi.confirmAdminManualPaymentLink(link.id));
      this.replaceLink(updated);
      void this.loadPaymentLinks();
      await this.loadProfilesOnly();
      await this.loadRecipientMonthlySummary();
    } catch (error) {
      const routeCode = mobilePaymentRouteErrorCode(error);
      if (routeCode === 'ACTUAL_RECIPIENT_REQUIRED') {
        const orderId = Number(link.orderId);
        if (!Number.isSafeInteger(orderId) || orderId <= 0) {
          this.error.set('У платежа нет корректного заказа, поэтому безопасный выбор фактического получателя недоступен.');
        } else {
          try {
            const outcome = await this.manualCardPaymentFlow.confirm(orderId);
            if (mobileManualCardPaymentIsCompleted(outcome?.result)) {
              await this.load();
            } else if (outcome?.result.status === 'SPECIALIST_REVIEW_PENDING') {
              await this.load();
            }
          } catch (typedError) {
            this.error.set(mobilePaymentRouteErrorMessage(
              typedError,
              'Не удалось загрузить безопасный выбор фактического получателя.'
            ));
          }
        }
      } else {
        this.error.set(routeCode
          ? mobilePaymentRouteErrorMessage(error, 'Не удалось подтвердить ручную оплату.')
          : this.errorMessage(error, 'Не удалось подтвердить ручную оплату.'));
      }
    } finally {
      this.mutatingId.set(null);
    }
  }

  /** Same form as on the site: the amount and the receipt time are typed from the statement, then checked. */
  openContractorAudit(link: AdminPaymentLinkResponse): void {
    if (!this.canConfirmContractorSource(link) || this.mutatingId()) return;
    this.paymentAuditAction.set('contractor');
    this.paymentAuditLink.set(link);
    this.paymentAuditAmount.set('');
    this.paymentAuditEffectiveAt.set('');
    this.paymentAuditStatementChecked.set(false);
    this.paymentAuditNote.set('');
    this.paymentAuditError.set(null);
  }

  async openUnpaidAudit(link: AdminPaymentLinkResponse): Promise<void> {
    if (!this.canCloseManualAsUnpaid(link) || this.mutatingId()) return;
    const confirmed = await this.confirm.confirm({
      title: 'Платежа нет',
      message: `Вы проверили выписку счёта или карты получателя и подтверждаете, что перевод по заказу №${link.orderId ?? '-'} на сумму ${this.money(link.amount)} НЕ поступил? Будет закрыта только эта ручная инструкция. Заказ не будет отмечен оплаченным и не перейдёт в статус «Не оплачено».`,
      confirmText: 'Да, платежа нет',
      danger: true
    });
    if (!confirmed) return;
    this.paymentAuditAction.set('unpaid');
    this.paymentAuditLink.set(link);
    this.paymentAuditAmount.set('');
    this.paymentAuditEffectiveAt.set('');
    this.paymentAuditStatementChecked.set(false);
    this.paymentAuditNote.set('');
    this.paymentAuditError.set(null);
  }

  closePaymentAudit(): void {
    if (this.mutatingId() === this.paymentAuditLink()?.id) return;
    this.paymentAuditLink.set(null);
    this.paymentAuditAction.set(null);
    this.paymentAuditError.set(null);
  }

  async submitPaymentAudit(): Promise<void> {
    const link = this.paymentAuditLink();
    const action = this.paymentAuditAction();
    if (!link || !action || this.mutatingId()) return;
    const reason = this.paymentAuditNote().trim();
    const total = confirmedTotalKopecks(this.paymentAuditAmount(), link.amountKopecks);
    if (!reason) {
      this.paymentAuditError.set('Для истории сверки требуется заметка о проверенной выписке.');
      return;
    }
    if (!this.paymentAuditStatementChecked()) {
      this.paymentAuditError.set('Подтвердите, что проверили выписку получателя.');
      return;
    }
    if (action === 'contractor' && (total === null || !this.canConfirmContractorSource(link))) {
      this.paymentAuditError.set('Проверьте сумму: она должна быть больше нуля и не превышать сумму счёта.');
      return;
    }
    if (action === 'contractor' && !validReceiptEffectiveAt(this.paymentAuditEffectiveAt())) {
      this.paymentAuditError.set('Укажите существующие дату и время поступления как в выписке получателя.');
      return;
    }
    if (action === 'unpaid' && !this.canCloseManualAsUnpaid(link)) {
      this.paymentAuditError.set('Эту инструкцию уже нельзя закрыть как неоплаченную. Обновите журнал.');
      return;
    }

    this.mutatingId.set(link.id);
    this.paymentAuditError.set(null);
    try {
      const updated = action === 'contractor'
        ? await firstValueFrom(this.paymentAdministrationApi.confirmAdminContractorPaymentSource(link.id, {
          recipientStatementChecked: true,
          paymentReceived: true,
          confirmedTotalKopecks: total!,
          effectiveAt: this.paymentAuditEffectiveAt(),
          reason
        }))
        : await firstValueFrom(this.paymentAdministrationApi.closeAdminManualPaymentLinkAsUnpaid(link.id, {
          recipientStatementChecked: true,
          paymentAbsent: true,
          note: reason
        }));
      this.replaceLink(updated);
      this.mutatingId.set(null);
      this.closePaymentAudit();
      void this.loadPaymentLinks();
      await this.loadProfilesOnly();
      await this.loadRecipientMonthlySummary();
    } catch (error) {
      this.paymentAuditError.set(this.errorMessage(error, action === 'contractor'
        ? 'Не удалось сохранить сверку по выбранному счёту.'
        : 'Не удалось закрыть ручную инструкцию.'));
    } finally {
      this.mutatingId.set(null);
    }
  }

  async updateManualTaskStatus(task: ManualPaymentTaskResponse, status: ManualPaymentTaskStatus): Promise<void> {
    if (!task?.id || this.mutatingTaskId()) {
      return;
    }

    this.mutatingTaskId.set(task.id);
    this.error.set(null);
    try {
      const updated = await firstValueFrom(this.manualPaymentTasksApi.updateAdminManualPaymentTaskStatus(task.id, status));
      this.manualTasks.update((tasks) => tasks.map((item) => item.id === updated.id ? updated : item));
    } catch (error) {
      this.error.set(this.errorMessage(error, 'Не удалось обновить ручное задание.'));
    } finally {
      this.mutatingTaskId.set(null);
    }
  }

  startManualTaskEdit(task: ManualPaymentTaskResponse): void {
    if (!task?.id || task.status === 'COMPLETED' || task.status === 'CANCELED') return;
    this.manualTaskEditEpoch += 1;
    this.editingTaskId.set(task.id);
    this.editTaskPaymentType.set(task.manualPaymentType === 'EXTERNAL_LINK' ? 'EXTERNAL_LINK' : 'MOBILE_BANK');
    this.editTaskPhone.set(task.manualPhone ?? '');
    this.editTaskRecipient.set(task.manualRecipientName || DEFAULT_MANUAL_RECIPIENT_NAME);
    this.editTaskPaymentUrl.set(task.manualPaymentUrl ?? '');
    this.editTaskPaymentButtonLabel.set(task.manualPaymentButtonLabel || DEFAULT_MANUAL_PAYMENT_BUTTON_LABEL);
    this.editTaskAmountRubles.set(String((task.targetAmountKopecks ?? 0) / 100));
    this.editTaskComment.set(task.comment ?? '');
    this.editTaskAccountingTargetKey.set('');
    this.editTaskAccountingTargetAcknowledged.set(false);
    void this.loadEditTaskAccountingTargets(task);
  }

  cancelManualTaskEdit(): void {
    this.manualTaskEditEpoch += 1;
    this.editingTaskId.set(null);
    this.editTaskAccountingTargets.set([]);
    this.editTaskAccountingTargetKey.set('');
    this.editTaskAccountingTargetAcknowledged.set(false);
    this.editTaskAccountingTargetError.set(null);
    this.editTaskAccountingPreviewEpoch += 1;
  }

  setEditTaskPaymentType(value: ManualPaymentType): void {
    this.editTaskPaymentType.set(value);
  }

  setEditTaskAmountRubles(value: string | number | null): void {
    this.editTaskAmountRubles.set(value == null ? '' : String(value));
    void this.loadEditTaskAccountingTargets();
  }

  setEditTaskAccountingTarget(value: string | null): void {
    this.editTaskAccountingTargetKey.set(value?.trim() ?? '');
    this.editTaskAccountingTargetAcknowledged.set(false);
  }

  setEditTaskAccountingTargetAcknowledged(value: boolean): void {
    this.editTaskAccountingTargetAcknowledged.set(Boolean(value));
  }

  canSaveManualTaskEdit(task: ManualPaymentTaskResponse): boolean {
    const hasBankTarget = this.editTaskPaymentType() === 'EXTERNAL_LINK'
      ? Boolean(this.editTaskPaymentUrl().trim()) && Boolean(this.editTaskRecipient().trim())
      : Boolean(this.editTaskPhone().trim()) && Boolean(this.editTaskRecipient().trim());
    return this.pageVisible && !this.destroyed && this.editingTaskId() === task.id && this.mutatingTaskId() == null
      && this.editTaskTargetKopecks() >= Math.max(1, task.reservedAmountKopecks ?? 0)
      && hasBankTarget && !this.editTaskAccountingTargetsLoading()
      && mobileManualTaskTargetValid(this.selectedEditTaskAccountingTarget(), this.editTaskAccountingTargetAcknowledged());
  }

  async saveManualTaskEdit(task: ManualPaymentTaskResponse): Promise<void> {
    const accountingTarget = this.selectedEditTaskAccountingTarget();
    if (!this.canSaveManualTaskEdit(task) || !accountingTarget) return;
    const pageTicket = this.pageReads.capture();
    const editEpoch = this.manualTaskEditEpoch;
    const ownsEditor = () => this.pageReads.accepts(pageTicket) && editEpoch === this.manualTaskEditEpoch
      && this.editingTaskId() === task.id;
    this.mutatingTaskId.set(task.id);
    try {
      const updated = await firstValueFrom(this.manualPaymentTasksApi.updateAdminManualPaymentTask(task.id, {
        manualPaymentType: this.editTaskPaymentType(), manualPhone: this.editTaskPhone().trim(),
        manualRecipientName: this.editTaskRecipient().trim(), manualPaymentUrl: this.editTaskPaymentUrl().trim(),
        manualPaymentButtonLabel: this.editTaskPaymentButtonLabel().trim(), targetAmountKopecks: this.editTaskTargetKopecks(),
        comment: this.editTaskComment().trim() || null,
        manualPaymentUrlReplacementConfirmed: this.editTaskPaymentType() === 'EXTERNAL_LINK' && !task.manualPaymentUrl?.trim() && Boolean(this.editTaskPaymentUrl().trim()),
        accountingTargetKind: accountingTarget.kind, accountingTargetProfileId: accountingTarget.profileId ?? null,
        accountingTargetOverrunAcknowledged: this.editTaskAccountingTargetAcknowledged(), expectedGeneration: task.generation ?? null
      }));
      if (this.pageReads.accepts(pageTicket)) {
        this.manualTasks.update(tasks => tasks.map(item => item.id === updated.id ? updated : item));
      }
      if (ownsEditor()) this.cancelManualTaskEdit();
    } catch (error) {
      if (ownsEditor()) this.error.set(this.errorMessage(error, 'Не удалось сохранить ручное задание.'));
    } finally {
      if (this.mutatingTaskId() === task.id) this.mutatingTaskId.set(null);
    }
  }

  copy(value: string | null | undefined, key: string): void {
    const text = value?.trim();
    if (!text) {
      return;
    }

    void navigator.clipboard.writeText(text).then(() => {
      this.copied.set(key);
      window.setTimeout(() => {
        if (this.copied() === key) {
          this.copied.set(null);
        }
      }, 1400);
    }).catch(() => {
      this.error.set('Не удалось скопировать текст.');
    });
  }

  openUrl(value: string | null | undefined): void {
    void this.externalLink.openPayment(value, 'payment');
  }

  statusCount(filter: PaymentStatusFilter): number {
    return this.links().filter((link) => this.matchesStatusFilter(link, filter)).length;
  }

  /**
   * A chip shows only a count that matches its list: the selected filter's own total, or the overview
   * counts read with «Все» for the same search, dates and source. Otherwise «·» instead of a guess.
   */
  statusTotal(filter: PaymentStatusFilter): number | string {
    if (filter === this.statusFilter()) {
      return this.paymentTotalElements();
    }
    const overview = this.overviewSummary();
    if (!overview || overview.key !== this.journalOverviewKey()) {
      return '·';
    }
    const summary = overview.summary;
    switch (filter) {
      case 'all':
        return summary.totalElements;
      case 'paid':
        return summary.paid;
      case 'refunded':
        return summary.refunded;
      case 'active':
        return summary.active ?? '·';
      case 'created':
        return summary.created ?? '·';
      case 'manual':
        return summary.manual ?? '·';
      case 'failed':
        return summary.failed ?? '·';
      default:
        return '·';
    }
  }

  private journalOverviewKey(): string {
    return [this.search().trim(), this.paymentSource(), this.dateFrom(), this.dateTo()].join('|');
  }

  paymentTitle(link: AdminPaymentLinkResponse): string {
    return link.companyTitle || link.filialTitle || `Заказ ${link.orderId ?? '-'}`;
  }

  paymentAddress(link: AdminPaymentLinkResponse): string {
    return link.filialTitle?.trim() || '';
  }

  paymentCategory(link: AdminPaymentLinkResponse): string {
    return link.description?.trim() || '';
  }

  paymentMethodLabel(link: AdminPaymentLinkResponse): string {
    if (this.isManualPayment(link)) {
      return this.isExternalManualPayment(link) ? 'Ссылка Альфа' : 'Телефон';
    }
    return link.paymentMethod === 'SBP_QR' ? 'СБП' : 'Форма банка';
  }

  manualRecipientDisplay(link: AdminPaymentLinkResponse): string {
    const recipient = link.manualRecipientName?.trim() ?? '';
    const specialist = link.specialistName?.trim() ?? '';
    if (recipient && specialist && recipient.localeCompare(specialist, 'ru', { sensitivity: 'base' }) === 0) {
      return `Получатель и специалист: ${recipient}`;
    }
    if (recipient && specialist) {
      return `Получатель: ${recipient} · Специалист: ${specialist}`;
    }
    if (recipient) {
      return `Получатель: ${recipient}`;
    }
    if (specialist) {
      return `Специалист: ${specialist}`;
    }
    return 'Получатель и специалист не указаны';
  }

  manualSourceLabel(link: AdminPaymentLinkResponse): string {
    if (link.manualSource === 'MANUAL_TASK') {
      return link.manualTaskTitle ? `Задание: ${link.manualTaskTitle}` : 'Ручное задание';
    }
    return this.isManualPayment(link) ? 'Лимит профиля' : '';
  }

  recipientSummaryRecipientLabel(item: ManualPaymentRecipientMonthlySummaryItem): string {
    return manualPaymentAccountingRecipientLabel(item);
  }

  manualTaskTargetLine(task: ManualPaymentTaskResponse): string {
    if (this.isExternalManualTask(task)) {
      return `${task.manualPaymentUrl?.trim() || 'ссылка не настроена'} · ${task.managerTitle || task.username}`;
    }
    return `${task.manualPhone || 'телефон не указан'} · ${task.managerTitle || task.username}`;
  }

  manualTaskTitle(task: ManualPaymentTaskResponse): string {
    return task.manualRecipientName || 'Получатель не указан';
  }

  manualTaskProgressPercent(task: ManualPaymentTaskResponse): number {
    if (!task.targetAmountKopecks) {
      return 0;
    }
    return Math.min(100, Math.round((task.reservedAmountKopecks / task.targetAmountKopecks) * 100));
  }

  manualTaskStatusLabel(status: string): string {
    switch (status) {
      case 'ACTIVE':
        return 'Активно';
      case 'PAUSED':
        return 'Пауза';
      case 'COMPLETED':
        return 'Выполнено';
      case 'CANCELED':
        return 'Отменено';
      default:
        return status || 'Неизвестно';
    }
  }

  isManualPayment(link: AdminPaymentLinkResponse): boolean {
    return link.paymentMethod === 'MANUAL_MOBILE_BANK' || link.paymentMethod === 'MANUAL_EXTERNAL_LINK';
  }

  isExternalManualPayment(link: AdminPaymentLinkResponse): boolean {
    return this.isManualPayment(link)
      && (link.manualPaymentType === 'EXTERNAL_LINK' || link.paymentMethod === 'MANUAL_EXTERNAL_LINK');
  }

  isExternalManualTask(task: ManualPaymentTaskResponse): boolean {
    return task.manualPaymentType === 'EXTERNAL_LINK';
  }

  canConfirmManual(link: AdminPaymentLinkResponse): boolean {
    return !link.archived
      && !this.specialistReviewForLink(link.id)
      && this.isManualPayment(link)
      && link.manualSource !== 'CONTRACTOR_PAYMENT_PROFILE'
      && (link.status === 'WAITING_MANUAL_PAYMENT' || link.status === 'MANUAL_REPORTED');
  }

  canConfirmContractorSource(link: AdminPaymentLinkResponse): boolean {
    return canConfirmContractorPaymentSource(link);
  }

  canCloseManualAsUnpaid(link: AdminPaymentLinkResponse): boolean {
    return !this.specialistReviewForLink(link.id) && canCloseManualPaymentAsUnpaid(link);
  }

  specialistReviewForLink(linkId: number): SpecialistPaymentReview | undefined {
    return this.specialistOpenReviews().find(review => review.paymentLinkId === linkId);
  }

  payRowTone(link: AdminPaymentLinkResponse): PaymentRowTone {
    return paymentRowTone(link, this.specialistReviewForLink(link.id)?.status);
  }

  payRowStatus(link: AdminPaymentLinkResponse): string {
    return paymentRowStatus(link, this.specialistReviewForLink(link.id)?.status);
  }

  payRowAmount(link: AdminPaymentLinkResponse): string {
    return paymentRowAmount(link);
  }

  payRowRoute(link: AdminPaymentLinkResponse): string {
    return paymentRowRoute(link);
  }

  payRowFacts(link: AdminPaymentLinkResponse): string {
    return paymentRowFacts(link);
  }

  payRowLabel(link: AdminPaymentLinkResponse): string {
    return paymentRowLabel(link, this.paymentTitle(link), this.specialistReviewForLink(link.id)?.status);
  }

  /** What is known about the receipt of the payment; nothing is marked by hand. */
  receiptLine(link: AdminPaymentLinkResponse): PaymentReceiptLine | null {
    return paymentReceiptLine(link.receipt);
  }

  recipientRole(item: ManualPaymentRecipientMonthlySummaryItem): string {
    return bankRecipientRole(item);
  }

  recipientPeriod(item: ManualPaymentRecipientMonthlySummaryItem): string {
    return bankRecipientPeriod(item.firstConfirmedAt, item.lastConfirmedAt);
  }

  paymentsCount(count: number | null | undefined): string {
    return pluralPayments(Number(count ?? 0));
  }

  statusLabel(status: string): string {
    return paymentLinkStatusLabel(status);
  }

  statusClass(status: string): string {
    if (this.isPaid(status)) {
      return 'paid';
    }
    if (status === 'WAITING_MANUAL_PAYMENT' || status === 'MANUAL_REPORTED') {
      return 'manual';
    }
    if (this.isRefunded(status) || status === 'CANCELED') {
      return 'refunded';
    }
    if (status === 'REJECTED' || status === 'FAILED' || status === 'NEEDS_RECONCILIATION' || status === 'EXPIRED') {
      return 'failed';
    }
    return 'neutral';
  }

  rowTone(link: AdminPaymentLinkResponse): Tone {
    if (this.isPaid(link.status)) {
      return 'green';
    }
    if (this.isManualPayment(link) && (link.status === 'WAITING_MANUAL_PAYMENT' || link.status === 'MANUAL_REPORTED')) {
      return 'yellow';
    }
    if (this.isRefunded(link.status) || link.status === 'CANCELED') {
      return 'teal';
    }
    if (link.status === 'REJECTED' || link.status === 'FAILED' || link.status === 'NEEDS_RECONCILIATION' || link.status === 'EXPIRED') {
      return 'red';
    }
    if (link.status === 'CREATED' || link.status === 'INITIATED') {
      return 'yellow';
    }
    return 'blue';
  }

  money(value: number | null | undefined): string {
    return `${Math.round(Number(value || 0)).toLocaleString('ru-RU')} руб.`;
  }

  formatKopecks(value?: number | null): string {
    return `${new Intl.NumberFormat('ru-RU', {
      minimumFractionDigits: 0,
      maximumFractionDigits: 2
    }).format((value ?? 0) / 100)} руб.`;
  }

  shortDate(value: string | null | undefined): string {
    if (!value) {
      return '-';
    }
    const date = new Date(value);
    if (Number.isNaN(date.getTime())) {
      return value;
    }
    return date.toLocaleString('ru-RU', {
      day: '2-digit',
      month: '2-digit',
      hour: '2-digit',
      minute: '2-digit'
    });
  }

  private applyProfilesState(
    profiles: PaymentProfileResponse[],
    managers: ManagerPaymentProfileResponse[]
  ): void {
    this.profiles.set(profiles ?? []);
    this.managerProfiles.set(managers ?? []);
    this.profileAssignments.set(Object.fromEntries(
      (managers ?? []).map((manager) => [manager.managerId, manager.paymentProfileId ?? null])
    ));
    this.profilePolicies.set(Object.fromEntries(
      (profiles ?? []).map((profile) => [profile.id, this.profileToPolicyDraft(profile)])
    ));
    this.profileAssignmentsDirty.set(false);
    this.profilePoliciesDirty.set(false);
  }

  private async loadPaymentLinks(): Promise<void> {
    if (!this.pageVisible || this.destroyed) return;
    const ticket = this.pageReads.beginRead('journal');
    if (!ticket) return;
    const query = this.paymentLinkQuery();
    if (this.mode() === 'totals') void this.loadTotalsOverview();
    this.journalLoading.set(true);
    this.journalError.set(null);
    this.links.set([]);
    this.paymentSummary.set(null);
    this.paymentTotalElements.set(0);
    this.paymentTotalPages.set(0);
    try {
      const page = await this.pageReads.read(ticket, this.paymentAdministrationApi.getAdminTbankPaymentLinks(query));
      if (page && this.pageReads.accepts(ticket)) this.applyPaymentLinksPage(page);
    } catch (error) {
      if (this.pageReads.accepts(ticket)) this.journalError.set(this.errorMessage(error, 'Не удалось обновить журнал платежей.'));
    } finally {
      if (this.pageReads.accepts(ticket)) this.journalLoading.set(false);
    }
  }

  async loadRecipientMonthlySummary(): Promise<void> {
    if (!this.pageVisible || this.destroyed) return;
    const ticket = this.pageReads.beginRead('recipient-summary');
    if (!ticket) return;
    const loadEpoch = ++this.recipientSummaryLoadEpoch;
    this.loadingRecipientSummary.set(true);
    this.recipientSummaryError.set(null);
    try {
      const summary = await this.pageReads.read(ticket, this.manualPaymentTasksApi.getAdminManualRecipientMonthlySummary(this.recipientSummaryMonth()));
      if (!summary || !this.pageReads.accepts(ticket)) return;
      if (loadEpoch !== this.recipientSummaryLoadEpoch) {
        return;
      }
      this.recipientMonthlySummary.set(summary);
      this.recipientSummaryError.set(null);
    } catch (error) {
      if (loadEpoch !== this.recipientSummaryLoadEpoch) {
        return;
      }
      this.recipientSummaryError.set(this.errorMessage(error, 'Не удалось обновить сводку по получателям.'));
    } finally {
      if (loadEpoch === this.recipientSummaryLoadEpoch) {
        this.loadingRecipientSummary.set(false);
      }
    }
  }

  private startNewAdminTaskDraft(): void {
    this.adminTaskPhone.set('');
    this.adminTaskRecipient.set(DEFAULT_MANUAL_RECIPIENT_NAME);
    this.adminTaskPaymentType.set('MOBILE_BANK');
    this.adminTaskPaymentUrl.set(DEFAULT_MANUAL_PAYMENT_URL);
    this.adminTaskPaymentButtonLabel.set(DEFAULT_MANUAL_PAYMENT_BUTTON_LABEL);
    this.adminTaskAmountRubles.set('');
    this.adminTaskComment.set('');
    this.adminTaskAccountingTargets.set([]);
    this.adminTaskAccountingTargetKey.set('');
    this.adminTaskAccountingTargetAcknowledged.set(false);
    this.adminTaskAccountingTargetError.set(null);
    this.adminTaskAccountingPreviewEpoch += 1;
    this.adminTaskOperationKey.rotate();
  }

  /**
   * The figures of «Итоги» for every status. While the journal status is «Все» its own answer carries them;
   * under another status they are read apart for the same search, dates and source (the server returns no
   * fewer than ten rows; only the summary is used).
   */
  private async loadTotalsOverview(): Promise<void> {
    const epoch = ++this.totalsOverviewEpoch;
    this.totalsLoading.set(false);
    if (!this.pageVisible || this.destroyed || this.statusFilter() === 'all') return;
    const key = this.journalOverviewKey();
    this.totalsLoading.set(true);
    try {
      const page = await firstValueFrom(this.paymentAdministrationApi.getAdminTbankPaymentLinks(
        { ...this.paymentLinkQuery(), status: 'all', page: 0, size: 10 }));
      if (epoch !== this.totalsOverviewEpoch) return;
      if (page?.summary && key === this.journalOverviewKey()) {
        this.overviewSummary.set({ key, summary: page.summary });
      }
    } catch {
      // Old figures would read as fresh ones: the strip says they are not read.
      if (epoch === this.totalsOverviewEpoch) this.overviewSummary.set(null);
    } finally {
      if (epoch === this.totalsOverviewEpoch) this.totalsLoading.set(false);
    }
  }

  /** The answer to an action: the row, the open sheet and the list of «Решить» follow it. */
  private replaceLink(updated: AdminPaymentLinkResponse): void {
    // An answer to an action carries no chat look-up: keep what the journal already knew about the receipt.
    this.links.update((links) => links.map((item) => item.id === updated.id
      ? { ...updated, receipt: updated.receipt ?? item.receipt }
      : item));
    const open = this.selectedPayment();
    if (open?.id === updated.id) {
      this.selectedPayment.set({ ...updated, receipt: updated.receipt ?? open.receipt });
    }
    this.bankAttention?.load();
  }

  private applyPaymentLinksPage(page: AdminPaymentLinksPageResponse): void {
    this.links.set(page.items ?? []);
    const open = this.selectedPayment();
    if (open) {
      // The sheet shows the fresh row; a payment that left the page (another filter, another page) closes it.
      this.selectedPayment.set((page.items ?? []).find((item) => item.id === open.id) ?? null);
    }
    this.pageIndex.set(page.page ?? this.pageIndex());
    this.paymentTotalElements.set(page.totalElements ?? 0);
    this.paymentTotalPages.set(page.totalPages ?? 0);
    this.paymentSummary.set(page.summary ?? null);
    if (page.summary && this.statusFilter() === 'all') {
      this.overviewSummary.set({ key: this.journalOverviewKey(), summary: page.summary });
    }
    this.keepPageInRange();
  }

  private paymentLinkQuery(): {
    page: number;
    size: number;
    status: PaymentStatusFilter;
    search: string;
    source: PaymentLinkListSource;
    from: string;
    to: string;
    sortDirection: 'asc' | 'desc';
  } {
    return {
      page: this.pageIndex(),
      size: PAGE_SIZE,
      status: this.statusFilter(),
      search: this.search().trim(),
      source: this.paymentSource(),
      from: this.dateFrom(),
      to: this.dateTo(),
      sortDirection: this.sortDirection()
    };
  }

  private resetPageAndLoad(): void {
    this.resetPage();
    void this.loadPaymentLinks();
  }

  private matchesStatusFilter(link: AdminPaymentLinkResponse, filter: PaymentStatusFilter): boolean {
    switch (filter) {
      case 'active':
        return link.status === 'CREATED'
          || link.status === 'INITIATED'
          || link.status === 'AUTHORIZED'
          || link.status === 'WAITING_MANUAL_PAYMENT'
          || link.status === 'MANUAL_REPORTED';
      case 'paid':
        return this.isPaid(link.status);
      case 'refunded':
        return this.isRefunded(link.status) || link.status === 'CANCELED';
      case 'failed':
        return link.status === 'REJECTED'
          || link.status === 'FAILED'
          || link.status === 'NEEDS_RECONCILIATION';
      case 'created':
        return link.status === 'CREATED';
      case 'manual':
        return this.isManualPayment(link);
      default:
        return true;
    }
  }

  private async saveRuntimeSettings(request: UpdateTbankRuntimeSettingsRequest): Promise<void> {
    const previous = this.runtimeSettings();
    if (!previous) {
      return;
    }
    const optimistic = { ...previous, ...request };
    optimistic.testMode = optimistic.runtimeMode === 'TEST';
    optimistic.clientTbankEnabled = isBankPaymentInstructionSource(optimistic.paymentInstructionSource);
    this.runtimeSettings.set(optimistic);
    this.savingRuntimeSettings.set(true);
    this.error.set(null);
    try {
      const settings = await firstValueFrom(this.paymentConfigurationApi.updateAdminTbankRuntimeSettings(request));
      this.runtimeSettings.set(settings);
      this.status.update((status) => status ? {
        ...status,
        enabled: settings.tbankEnabled,
        paymentLinksEnabled: settings.paymentLinksEnabled,
        managerUiEnabled: settings.managerUiEnabled,
        applyConfirmedPayments: settings.applyConfirmedPayments,
        runtimeMode: settings.runtimeMode,
        testMode: settings.testMode
      } : status);
    } catch (error) {
      this.runtimeSettings.set(previous);
      this.error.set(this.errorMessage(error, 'Не удалось сохранить настройки банка.'));
    } finally {
      this.savingRuntimeSettings.set(false);
    }
  }

  private async loadProfilesOnly(): Promise<boolean> {
    try {
      const profiles = await firstValueFrom(this.paymentConfigurationApi.getAdminTbankPaymentProfiles());
      this.applyProfilesState(profiles.profiles, profiles.managers);
      return true;
    } catch {
      // Основная операция уже выполнена, не перебиваем ее результат ошибкой фонового обновления.
      return false;
    }
  }

  private profilePolicyRequest(): PaymentProfilePolicyRequest[] {
    return this.profiles().map((profile) => {
      const draft = this.policyDraft(profile.id);
      const manualMonthlyLimitKopecks = this.manualLimitKopecksFromDraft(draft.manualMonthlyLimitRubles);
      return {
        profileId: profile.id,
        paymentPolicy: draft.paymentPolicy,
        manualPaymentType: draft.manualPaymentType,
        manualPhone: draft.manualPhone.trim(),
        manualRecipientName: draft.manualRecipientName.trim() || DEFAULT_MANUAL_RECIPIENT_NAME,
        manualPaymentUrl: paymentTargetForUpdate(draft.manualPaymentUrl, profile.manualPaymentUrlConfigured),
        manualPaymentButtonLabel: draft.manualPaymentButtonLabel.trim() || DEFAULT_MANUAL_PAYMENT_BUTTON_LABEL,
        manualComment: draft.manualComment.trim(),
        manualMonthlySoftLimitKopecks: manualMonthlyLimitKopecks,
        manualMonthlyHardLimitKopecks: manualMonthlyLimitKopecks,
        manualPaymentUrlReplacementConfirmed: profile.manualPaymentUrlConfigured === false
          && Boolean(draft.manualPaymentUrl.trim())
      };
    });
  }

  private updateProfilePolicyDraft(profileId: number, patch: Partial<ProfilePolicyDraft>): void {
    this.profilePolicies.update((policies) => ({
      ...policies,
      [profileId]: {
        ...this.policyDraft(profileId),
        ...patch
      }
    }));
    this.profilePoliciesDirty.set(true);
  }

  private policyDraft(profileId: number): ProfilePolicyDraft {
    return this.profilePolicies()[profileId] ?? {
      paymentPolicy: 'T_BANK_ONLY',
      manualPaymentType: 'MOBILE_BANK',
      manualPhone: '',
      manualRecipientName: DEFAULT_MANUAL_RECIPIENT_NAME,
      manualPaymentUrl: DEFAULT_MANUAL_PAYMENT_URL,
      manualPaymentButtonLabel: DEFAULT_MANUAL_PAYMENT_BUTTON_LABEL,
      manualComment: '',
      manualMonthlyLimitRubles: String(DEFAULT_MANUAL_MONTHLY_LIMIT_RUBLES)
    };
  }

  private profileToPolicyDraft(profile: PaymentProfileResponse): ProfilePolicyDraft {
    return {
      paymentPolicy: profile.paymentPolicy ?? 'T_BANK_ONLY',
      manualPaymentType: (profile.manualPaymentType as ManualPaymentType | undefined) ?? 'MOBILE_BANK',
      manualPhone: profile.manualPhone ?? '',
      manualRecipientName: profile.manualRecipientName ?? DEFAULT_MANUAL_RECIPIENT_NAME,
      manualPaymentUrl: profile.manualPaymentUrl ?? DEFAULT_MANUAL_PAYMENT_URL,
      manualPaymentButtonLabel: profile.manualPaymentButtonLabel ?? DEFAULT_MANUAL_PAYMENT_BUTTON_LABEL,
      manualComment: profile.manualComment ?? '',
      manualMonthlyLimitRubles: String(this.kopecksToRubles(profile.manualMonthlyHardLimitKopecks)
        ?? this.kopecksToRubles(profile.manualMonthlySoftLimitKopecks)
        ?? DEFAULT_MANUAL_MONTHLY_LIMIT_RUBLES)
    };
  }

  private adminTaskTargetKopecks(): number {
    const value = Number(this.adminTaskAmountRubles());
    return Number.isFinite(value) && value > 0 ? Math.round(value * 100) : 0;
  }

  private editTaskTargetKopecks(): number {
    const value = Number(this.editTaskAmountRubles());
    return Number.isFinite(value) && value > 0 ? Math.round(value * 100) : 0;
  }

  private async loadAdminTaskAccountingTargets(): Promise<void> {
    const managerId = this.adminTaskManagerId();
    const amount = this.adminTaskTargetKopecks();
    const previousKey = this.adminTaskAccountingTargetKey();
    const epoch = ++this.adminTaskAccountingPreviewEpoch;
    this.adminTaskAccountingTargetAcknowledged.set(false);
    this.adminTaskAccountingTargetError.set(null);
    if (managerId == null || amount <= 0) {
      this.adminTaskAccountingTargets.set([]); this.adminTaskAccountingTargetKey.set('');
      this.adminTaskAccountingTargetsLoading.set(false); return;
    }
    this.adminTaskAccountingTargetsLoading.set(true);
    try {
      const options = await firstValueFrom(this.manualPaymentTasksApi.getAdminManualPaymentTaskAccountingTargets(managerId, amount));
      if (epoch !== this.adminTaskAccountingPreviewEpoch) return;
      const normalized = options ?? [];
      this.adminTaskAccountingTargets.set(normalized);
      const restored = normalized.find(option => option.key === previousKey)
        ?? mobileManualTaskRecommendedTarget(normalized);
      this.adminTaskAccountingTargetKey.set(restored?.key ?? '');
    } catch (error) {
      if (epoch !== this.adminTaskAccountingPreviewEpoch) return;
      this.adminTaskAccountingTargets.set([]); this.adminTaskAccountingTargetKey.set('');
      this.adminTaskAccountingTargetError.set(this.errorMessage(error, 'Не удалось рассчитать получателя.'));
    } finally {
      if (epoch === this.adminTaskAccountingPreviewEpoch) this.adminTaskAccountingTargetsLoading.set(false);
    }
  }

  private async loadEditTaskAccountingTargets(sourceTask?: ManualPaymentTaskResponse): Promise<void> {
    const task = sourceTask ?? this.manualTasks().find(item => item.id === this.editingTaskId());
    const amount = this.editTaskTargetKopecks();
    const previousKey = this.editTaskAccountingTargetKey();
    const epoch = ++this.editTaskAccountingPreviewEpoch;
    this.editTaskAccountingTargetAcknowledged.set(false);
    this.editTaskAccountingTargetError.set(null);
    if (!task?.managerId || amount <= 0) {
      this.editTaskAccountingTargets.set([]); this.editTaskAccountingTargetKey.set('');
      this.editTaskAccountingTargetsLoading.set(false);
      this.editTaskAccountingTargetError.set(task?.managerId ? null : 'У задания не найден менеджер.');
      return;
    }
    this.editTaskAccountingTargetsLoading.set(true);
    try {
      const options = await firstValueFrom(this.manualPaymentTasksApi.getAdminManualPaymentTaskAccountingTargets(task.managerId, amount, task.id));
      if (epoch !== this.editTaskAccountingPreviewEpoch) return;
      const normalized = options ?? [];
      const restored = normalized.find(option => option.key === previousKey)
        ?? mobileManualTaskTargetForSnapshot(normalized, task);
      this.editTaskAccountingTargets.set(normalized);
      this.editTaskAccountingTargetKey.set(restored?.key ?? '');
    } catch (error) {
      if (epoch !== this.editTaskAccountingPreviewEpoch) return;
      this.editTaskAccountingTargets.set([]); this.editTaskAccountingTargetKey.set('');
      this.editTaskAccountingTargetError.set(this.errorMessage(error, 'Не удалось пересчитать получателя.'));
    } finally {
      if (epoch === this.editTaskAccountingPreviewEpoch) this.editTaskAccountingTargetsLoading.set(false);
    }
  }

  private manualLimitKopecksFromDraft(value: string): number {
    const numeric = Number(value);
    return this.rublesToKopecks(Number.isFinite(numeric) ? numeric : null)
      ?? this.rublesToKopecks(DEFAULT_MANUAL_MONTHLY_LIMIT_RUBLES)
      ?? 0;
  }

  private rublesToKopecks(value: number | null | undefined): number | null {
    return value && value > 0 ? Math.round(value * 100) : null;
  }

  private kopecksToRubles(value?: number | null): number | null {
    return value && value > 0 ? value / 100 : null;
  }

  private isPaid(status: string): boolean {
    return status === 'CONFIRMED' || status === 'TEST_CONFIRMED' || status === 'AUTHORIZED';
  }

  private isRefunded(status: string): boolean {
    return status === 'REFUNDED'
      || status === 'PARTIAL_REFUNDED'
      || status === 'REVERSED'
      || status === 'PARTIAL_REVERSED';
  }

  private dateInputLabel(value: string): string {
    const [year, month, day] = value.split('-');
    return day && month && year ? `${day}.${month}.${year}` : value;
  }

  private keepPageInRange(): void {
    this.pageIndex.update((page) => Math.min(page, this.totalPages() - 1));
  }

  private errorMessage(error: unknown, fallback: string): string {
    if (typeof error === 'object' && error && 'error' in error) {
      const payload = (error as { error?: { detail?: string; message?: string } | string }).error;
      if (typeof payload === 'string' && payload.trim()) {
        return payload;
      }
      if (typeof payload === 'object' && payload) {
        if (payload.detail) {
          return payload.detail;
        }
        if (payload.message) {
          return payload.message;
        }
      }
    }
    return fallback;
  }
}
