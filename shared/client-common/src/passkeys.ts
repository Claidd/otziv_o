export const PASSKEY_REGISTER_ACTION = 'webauthn-register-passwordless';
export type PasskeyPurpose = 'register' | 'reauth';

export function watchPasskeyResume(
  refresh: () => void,
  untilNextBusinessDay: () => number,
  resumeEvents: { subscribe(listener: () => void): { unsubscribe(): void } }
): () => void {
  let timer: ReturnType<typeof setTimeout>;
  const midnight = () => {
    timer = setTimeout(() => { refresh(); midnight(); }, untilNextBusinessDay() + 100);
  };
  midnight();
  const subscription = resumeEvents.subscribe(refresh);
  return () => {
    clearTimeout(timer);
    subscription.unsubscribe();
  };
}
export const PASSKEY_PANEL_TEMPLATE = `
  @let p = panel();
  @if (settings) {
    @if (p.status?.available !== false) {
      <section class="passkeys" aria-label="Настройки быстрого входа">
        <button type="button" class="trigger" (click)="p.toggle()" [attr.aria-expanded]="p.expanded">
          Ключи быстрого входа
        </button>
        @if (p.expanded) {
          <p>Используйте отпечаток, лицо или код блокировки устройства для входа в свой аккаунт.</p>
          @if (p.status; as status) {
            @for (key of status.keys; track key.id) {
              <div class="key">
                <strong>{{ key.label || 'Ключ доступа' }}</strong>
                @if (p.confirmId === key.id) {
                  <span>Удалить этот ключ?</span>
                  <button type="button" (click)="p.remove(key.id)" [disabled]="p.busy">Да, удалить</button>
                  <button type="button" (click)="p.confirm(null)" [disabled]="p.busy">Отмена</button>
                } @else {
                  <button type="button" (click)="p.confirm(key.id)" [disabled]="p.busy">Удалить</button>
                }
              </div>
            } @empty { <p>Ключей пока нет.</p> }
            <button type="button" class="add-key" (click)="p.authenticate('register')" [disabled]="p.busy">Добавить ключ доступа</button>
          } @else {
            <button type="button" (click)="p.refresh(true)">Загрузить список</button>
          }
          @if (p.needsReauth) {
            <button type="button" (click)="p.authenticate('reauth')" [disabled]="p.busy">Подтвердить вход</button>
          }
          @if (p.message) { <p role="status">{{ p.message }}</p> }
        }
      </section>
    }
  } @else if (p.notice) {
    <aside class="offer" role="status">
      <p>{{ p.notice }}</p>
      <button type="button" (click)="p.clearNotice()">Закрыть</button>
    </aside>
  } @else if (p.offerVisible) {
    <aside class="offer" aria-label="Настроить быстрый вход">
      <strong>Добавить быстрый вход?</strong>
      <p>Входите по отпечатку, лицу или коду блокировки устройства. Вход по паролю останется доступен.</p>
      <div class="buttons">
        <button type="button" class="add-key" (click)="p.authenticate('register', true)" [disabled]="p.busy">Добавить</button>
        <button type="button" class="postpone" (click)="p.dismiss()" [disabled]="p.busy">В следующем месяце</button>
      </div>
      @if (p.message) { <p role="status">{{ p.message }}</p> }
    </aside>
  }
`;
export const PASSKEY_PANEL_STYLES = `
  :host{display:contents} .passkeys,.offer{font:inherit;color:var(--otziv-dark,#203045);background:var(--otziv-white,#fff)}
  .passkeys{padding:.7rem 1rem;margin:.4rem 0;border:1px solid #b5c3d4;border-radius:.65rem;text-align:start}
  .offer{position:fixed;z-index:1001;bottom:calc(4.75rem + env(safe-area-inset-bottom,0px));right:1rem;
    width:min(21rem,calc(100vw - 2rem));box-sizing:border-box;padding:1rem;border:1px solid #b5c3d4;
    border-radius:.8rem;box-shadow:0 .4rem 1.5rem #18314b33}
  p{margin:.5rem 0;line-height:1.45}.key{display:flex;flex-wrap:wrap;align-items:center;gap:.5rem}
  .key{padding:.5rem 0;border-top:1px solid #b5c3d4}.key strong{overflow-wrap:anywhere}
  button{cursor:pointer;border:1px solid #879bad;border-radius:.4rem;background:transparent;color:inherit;padding:.45rem .7rem;
    font:inherit;font-weight:600} button:disabled{opacity:.6}.trigger{border:0;padding:.25rem 0}
  .buttons {display:grid;gap:.25rem;margin-top:1rem}
  .add-key {
    min-height:44px;padding:.65rem 1.1rem;border:0;border-radius:.7rem;font-weight:700;
    background:#345f91;background:color-mix(in srgb,var(--otziv-primary,#6c9bcf) 70%,#102137);
    color:#fff;
  }
  :host-context(.otziv-dark-theme) .add-key {
    background:#a7c8ef;background:color-mix(in srgb,var(--otziv-primary,#7aa7dc) 76%,white);
    color:#132238;
  }
  .postpone {min-height:44px;padding:.45rem .75rem;border:0;border-radius:.7rem;font-size:.9em;font-weight:500}
  @media (hover:hover) {
    .add-key:hover:not(:disabled) {filter:brightness(1.07)}
    .postpone:hover:not(:disabled) {background:var(--otziv-light,#eef2f6)}
  }
  button:focus-visible {outline:3px solid var(--otziv-theme-control,#6495c9);outline-offset:3px}
`;
export interface PasskeyStatus {
  available: boolean;
  offerDue: boolean;
  keys: { id: string; label: string }[];
}
export interface PasskeyReturn {
  subject: string;
  purpose: PasskeyPurpose;
  completed: boolean;
  declinedOffer?: boolean;
}
interface PasskeyPort {
  status(): Promise<PasskeyStatus>;
  dismiss(): Promise<void>;
  remove(id: string): Promise<void>;
  authenticate(purpose: PasskeyPurpose, fromOffer: boolean): Promise<void>;
  month(): string;
  changed(): void;
}

/** Account-bound UI state shared by the website and the Android cabinet. */
export class PasskeyPanel {
  status: PasskeyStatus | null = null;
  expanded = false;
  busy = false;
  confirmId: string | null = null;
  needsReauth = false;
  message = '';
  notice = '';
  private subject = '';
  private month = '';
  private checkedAt = 0;
  private revision = 0;
  private reading = false;

  constructor(private readonly port: PasskeyPort) {}

  get offerVisible(): boolean {
    const status = this.status;
    return !!status && status.available && status.offerDue && !this.expanded;
  }

  account(subject: string): void {
    if (subject === this.subject) return;
    this.subject = subject;
    ++this.revision;
    this.status = null;
    this.expanded = this.busy = this.needsReauth = this.reading = false;
    this.confirmId = null;
    this.notice = this.message = this.month = '';
    this.checkedAt = 0;
    this.port.changed();
  }

  async refresh(force = false): Promise<void> {
    if (!this.subject || this.reading || this.busy) return;
    const month = this.port.month();
    if (!force && this.month === month && Date.now() - this.checkedAt < 300_000) return;
    const revision = this.revision;
    this.reading = true;
    this.month = month;
    this.checkedAt = Date.now();
    try {
      const status = await this.port.status();
      if (revision === this.revision) this.status = status;
    } catch {
      if (revision === this.revision && this.expanded) this.message = 'Не удалось загрузить список ключей. Повторите попытку.';
    } finally {
      if (revision === this.revision) {
        this.reading = false;
        this.port.changed();
      }
    }
  }

  toggle(): void {
    this.notice = '';
    this.expanded = !this.expanded;
    this.message = '';
    this.confirmId = null;
    this.needsReauth = false;
    this.port.changed();
    if (this.expanded) void this.refresh(true);
  }

  async dismiss(): Promise<void> {
    await this.mutate(async () => {
      await this.port.dismiss();
      return () => { if (this.status) this.status = { ...this.status, offerDue: false }; };
    }, 'Не удалось сохранить отказ. Повторите попытку.');
  }

  async authenticate(purpose: PasskeyPurpose, fromOffer = false): Promise<void> {
    await this.mutate(async () => {
      await this.port.authenticate(purpose, fromOffer);
      return () => {};
    }, 'Не удалось открыть подтверждение входа.');
  }

  clearNotice(): void {
    this.notice = '';
    this.port.changed();
  }

  returned(result: PasskeyReturn, atCabinet = true): void {
    if (result.subject !== this.subject) return;
    // A native browser can return before its open() promise settles. The
    // verified callback supersedes that transition and any earlier status read.
    ++this.revision;
    this.busy = this.reading = false;
    this.confirmId = null;
    this.needsReauth = false;
    if (result.purpose === 'register' && result.declinedOffer && !result.completed) {
      this.expanded = false;
      this.notice = '';
      const subject = this.subject;
      void this.dismiss().then(() => {
        if (this.subject === subject) void this.refresh(true);
      });
      return;
    }
    this.expanded = atCabinet;
    this.message = !result.completed ? 'Действие не завершено.'
      : result.purpose === 'reauth' ? 'Вход подтверждён. Выберите ключ и подтвердите удаление.'
      : 'Проверьте список ключей в личном кабинете.';
    this.notice = atCabinet ? '' : this.message;
    this.port.changed();
    void this.refresh(true);
  }

  confirm(id: string | null): void {
    this.confirmId = id;
    this.message = '';
    this.needsReauth = false;
    this.port.changed();
  }

  async remove(id: string): Promise<void> {
    if (this.confirmId !== id || !this.status?.keys.some(key => key.id === id)) return;
    await this.mutate(async () => {
      try {
        await this.port.remove(id);
      } catch (error) {
        const response = error as { status?: number; error?: {code?: string} };
        if (response?.status !== 403 || response.error?.code !== 'PASSKEY_REAUTH_REQUIRED') throw error;
        return () => {
          this.needsReauth = true;
          this.message = 'Подтвердите вход для удаления ключа.';
          this.confirmId = null;
        };
      }
      return () => {
        if (this.status) this.status = { ...this.status, keys: this.status.keys.filter(key => key.id !== id) };
        this.confirmId = null;
        this.message = 'Ключ удалён.';
      };
    }, 'Не удалось удалить ключ.');
  }

  private async mutate(action: () => Promise<() => void>, failure: string): Promise<void> {
    if (this.busy || !this.subject) return;
    const revision = ++this.revision;
    this.reading = false;
    this.busy = true;
    this.message = '';
    this.port.changed();
    try {
      const apply = await action();
      if (revision === this.revision) apply();
    } catch {
      if (revision === this.revision) this.message = failure;
    } finally {
      if (revision === this.revision) {
        this.busy = false;
        this.port.changed();
      }
    }
  }
}
