import { Component, input, output } from '@angular/core';

@Component({
  selector: 'app-search-bar',
  standalone: true,
  template: `
    <form role="search" (submit)="submit($event, query.value)">
      <input #query type="search" name="keyword" [value]="keyword()" maxlength="200"
        aria-label="ค้นหาสินค้า" placeholder="ค้นหาการ์ด เด็ค และอุปกรณ์…" />
      <button type="submit">ค้นหา</button>
    </form>
  `,
  styles: [`
    :host { display: block; min-width: 0; }
    form { display: flex; gap: 6px; padding: 5px; border: 1px solid var(--store-border); background: var(--store-surface); border-radius: 12px; }
    input { flex: 1; min-width: 0; width: auto; border: 0; background: transparent; color: var(--store-text); padding: 10px; }
    button { border: 0; border-radius: 8px; background: var(--store-action); color: white; padding: 10px 18px; font-weight: 600; }
    input:focus-visible { outline: 2px solid var(--store-accent); }
  `],
})
export class SearchBarComponent {
  keyword = input('');
  searched = output<string>();
  submit(event: Event, value: string) {
    event.preventDefault();
    this.searched.emit(value.trim());
  }
}
