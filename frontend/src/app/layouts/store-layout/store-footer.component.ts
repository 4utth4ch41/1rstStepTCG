import { Component } from '@angular/core';
import { RouterLink } from '@angular/router';

@Component({
  selector: 'app-store-footer', standalone: true, imports: [RouterLink],
  template: `
    <footer>
      <div class="footer-inner">
        <div><strong>1srtStep<span>TCG</span></strong><p>ทุกเด็คเริ่มต้นด้วยก้าวแรก<br />การ์ดและอุปกรณ์สำหรับไฟท์ครั้งต่อไป</p></div>
        <nav aria-label="ลิงก์ท้ายหน้า"><a routerLink="/shop">หน้าร้าน</a><a routerLink="/shop" fragment="catalog">เลือกชมสินค้า</a><a routerLink="/login">เข้าสู่ระบบ</a></nav>
        <p>CARDFIGHT!! VANGUARD<br />ภาษาไทย · ราคาเป็นเงินบาท</p>
      </div>
      <div class="copyright">© {{ year }} 1srtStepTCG</div>
    </footer>
  `,
  styles: [`
    footer { background: var(--store-surface); color: var(--store-muted); border-top: 1px solid var(--store-border); padding: 38px 28px 20px; font-size: 12px; text-align: left; }
    .footer-inner { max-width: 1224px; margin: auto; display: flex; justify-content: space-between; gap: 28px; flex-wrap: wrap; }
    strong { font-size: 22px; color: var(--store-text); } strong span { color: var(--store-accent); } p { line-height: 1.9; }
    nav { display: flex; flex-direction: column; gap: 14px; } a:hover { color: var(--store-accent); }
    .copyright { max-width: 1224px; margin: 28px auto 0; padding-top: 18px; border-top: 1px solid var(--store-border); }
  `],
})
export class StoreFooterComponent { readonly year = new Date().getFullYear(); }
