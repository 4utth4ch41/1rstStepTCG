import { Component, inject, input, output } from '@angular/core';
import { Router, RouterLink, RouterLinkActive } from '@angular/router';
import { Auth } from '../../core/auth/auth.service';
import { ThemeService } from '../../core/theme/theme.service';
import { SearchBarComponent } from '../../shared/search-bar/search-bar.component';

@Component({
  selector: 'app-store-header',
  standalone: true,
  imports: [RouterLink, RouterLinkActive, SearchBarComponent],
  template: `
    <a class="skip-link" href="#store-content">ข้ามไปเนื้อหา</a>
    <div class="announcement">ทุกเด็คเริ่มต้นด้วยก้าวแรก · CARDFIGHT!! VANGUARD</div>
    <header class="store-header">
      <div class="header-inner">
        <a class="store-logo" routerLink="/shop" aria-label="1srtStepTCG หน้าร้าน">
          <span class="logo-mark" aria-hidden="true">1S</span><span>1srtStep<b>TCG</b></span>
        </a>
        <app-search-bar [keyword]="keyword()" (searched)="search($event)" />
        <div class="account-actions">
          <button type="button" class="theme-button" (click)="theme.toggle()"
            [attr.aria-pressed]="theme.theme() === 'dark'" aria-label="เปิดธีมมืด">
            {{ theme.theme() === 'dark' ? '☾ โหมดมืด' : '☀ โหมดสว่าง' }}
          </button>
          @if (auth.user(); as user) {
            <a [routerLink]="auth.destination(user)">{{ user.displayName }}</a>
            <button type="button" (click)="loggedOut.emit()" [disabled]="busy()">{{ busy() ? 'กำลังออก…' : 'ออกจากระบบ' }}</button>
          } @else {
            <a routerLink="/login">เข้าสู่ระบบ / สมัครสมาชิก</a>
          }
        </div>
      </div>
      <nav aria-label="เมนูหลักหน้าร้าน">
        <a routerLink="/shop" routerLinkActive="selected">หน้าร้าน</a>
        <a routerLink="/shop" fragment="catalog">สินค้าทั้งหมด</a>
        @if (auth.user()?.role === 'CUSTOMER') {
          <a routerLink="/my-orders" routerLinkActive="selected">คำสั่งซื้อของฉัน</a>
        }
        @if (auth.user(); as user) {
          <a [routerLink]="auth.destination(user)" routerLinkActive="selected">{{ user.role === 'ADMIN' ? 'จัดการร้าน' : 'บัญชีของฉัน' }}</a>
        }
      </nav>
    </header>
  `,
  styleUrl: './store-header.component.css',
})
export class StoreHeaderComponent {
  auth = inject(Auth);
  theme = inject(ThemeService);
  private router = inject(Router);
  busy = input(false);
  keyword = input('');
  loggedOut = output<void>();
  search(keyword: string) { void this.router.navigate(['/shop'], { queryParams: { keyword: keyword || null } }); }
}
