import { Component, ElementRef, EventEmitter, Input, Output, inject } from '@angular/core';

export type BankTabKey = 'inbox' | 'payments' | 'totals' | 'settings';

export interface BankTab {
  key: BankTabKey;
  label: string;
  icon: string;
  /** Matters waiting for a person; shown as a badge when above zero. */
  count?: number | null;
}

export const BANK_TAB_KEYS: readonly BankTabKey[] = ['inbox', 'payments', 'totals', 'settings'];

/** Reads a tab from the address; anything unknown opens «Решить». */
export function bankTabFromParam(value: string | null | undefined): BankTabKey {
  return BANK_TAB_KEYS.includes(value as BankTabKey) ? value as BankTabKey : 'inbox';
}

/** The four sections of «Банк»: one is on screen at a time, so the page is no longer one long scroll. */
@Component({
  selector: 'app-bank-tabs',
  templateUrl: './bank-tabs.component.html',
  styleUrl: './bank-tabs.component.scss'
})
export class BankTabsComponent {
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);

  @Input() tabs: readonly BankTab[] = [];
  @Input() active: BankTabKey = 'inbox';
  @Output() readonly select = new EventEmitter<BankTabKey>();

  onKeydown(event: KeyboardEvent, key: BankTabKey): void {
    const index = this.tabs.findIndex(tab => tab.key === key);
    if (index < 0) return;
    let next = index;
    if (event.key === 'ArrowRight') next = (index + 1) % this.tabs.length;
    else if (event.key === 'ArrowLeft') next = (index - 1 + this.tabs.length) % this.tabs.length;
    else if (event.key === 'Home') next = 0;
    else if (event.key === 'End') next = this.tabs.length - 1;
    else return;
    event.preventDefault();
    const target = this.tabs[next];
    this.select.emit(target.key);
    queueMicrotask(() => this.host.nativeElement.querySelector<HTMLElement>(`#bank-tab-${target.key}`)?.focus());
  }
}
