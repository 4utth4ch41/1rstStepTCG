import { DOCUMENT } from '@angular/common';
import { Injectable, inject, signal } from '@angular/core';

type Theme = 'light' | 'dark';

@Injectable({ providedIn: 'root' })
export class ThemeService {
  private document = inject(DOCUMENT);
  readonly theme = signal<Theme>('light');

  constructor() {
    const view = this.document.defaultView;
    let initial: Theme = view?.matchMedia?.('(prefers-color-scheme: dark)').matches ? 'dark' : 'light';
    try {
      const stored = view?.localStorage.getItem('firststep-theme');
      if (stored === 'light' || stored === 'dark') initial = stored;
    } catch { /* Storage can be disabled by the browser. */ }
    this.apply(initial);
  }

  toggle() {
    this.apply(this.theme() === 'light' ? 'dark' : 'light');
    try { this.document.defaultView?.localStorage.setItem('firststep-theme', this.theme()); }
    catch { /* The theme still works for this visit without persistence. */ }
  }

  private apply(theme: Theme) {
    this.theme.set(theme);
    this.document.documentElement.dataset['theme'] = theme;
  }
}
