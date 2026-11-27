import { Component, inject, input } from '@angular/core';
import { DecimalPipe } from '@angular/common';
import { Router, RouterLink } from '@angular/router';
import type { Product } from '../product.model';
import { ProductGalleryComponent } from '../product-gallery/product-gallery.component';

@Component({
  selector: 'app-product-card', standalone: true,
  imports: [DecimalPipe, RouterLink, ProductGalleryComponent],
  template: `
    <article [class.demo]="demo()" (click)="open($event)">
      <div class="gallery"><app-product-gallery [images]="product().imageUrls" [productName]="product().name" /></div>
      <div class="card-content">
        <span class="product-label">{{ demo() ? 'ข้อมูลตัวอย่าง' : 'CARDFIGHT!! VANGUARD' }}</span>
        <h3>@if (demo()) { {{ product().name }} } @else { <a [routerLink]="['/products', product().id]">{{ product().name }}</a> }</h3>
        <p class="description">{{ product().description || 'ดูรายละเอียดสินค้าเพิ่มเติม' }}</p>
        <div class="price">฿{{ product().price | number:'1.2-2' }}</div>
        <p class="stock" [class.sold-out]="product().stock === 0">{{ product().stock > 0 ? 'คงเหลือ ' + product().stock + ' ชิ้น' : 'สินค้าหมด' }}</p>
        @if (!demo()) { <a class="detail-link" [routerLink]="['/products', product().id]">ดูรายละเอียด <span aria-hidden="true">↗</span></a> }
      </div>
    </article>
  `,
  styles: [`
    :host { display: block; min-width: 0; } article { height: 100%; overflow: hidden; border: 1px solid var(--store-border); border-radius: 16px; background: var(--store-surface); transition: transform .15s, box-shadow .15s; cursor: pointer; }
    article:hover, article:focus-within { transform: translateY(-3px); box-shadow: 0 8px 24px #00000010; } article.demo { cursor: default; }
    .gallery { padding: 16px; background: var(--store-soft); } .card-content { padding: 18px; } .product-label { color: var(--store-muted); font-size: 9px; letter-spacing: 1px; }
    h3 { font-size: 15px; line-height: 1.6; margin: 10px 0; overflow-wrap: anywhere; } a:hover { text-decoration: underline; }
    .description { color: var(--store-muted); font-size: 12px; line-height: 1.8; display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; }
    .price { color: var(--store-accent); font-size: 23px; font-weight: 800; } .stock { color: var(--store-muted); font-size: 11px; } .sold-out { color: var(--store-accent); }
    .detail-link { display: flex; justify-content: space-between; border-top: 1px solid var(--store-border); padding-top: 14px; font-size: 12px; }
    @media(prefers-reduced-motion: reduce) { article { transition: none; } article:hover { transform: none; } }
  `],
})
export class ProductCardComponent {
  product = input.required<Product>();
  demo = input(false);
  private router = inject(Router);
  open(event: MouseEvent) {
    if (this.demo() || event.button !== 0 || event.ctrlKey || event.metaKey || event.shiftKey || event.altKey) return;
    if (event.target instanceof Element && event.target.closest('button, a')) return;
    void this.router.navigate(['/products', this.product().id]);
  }
}
