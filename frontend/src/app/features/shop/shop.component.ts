import { ChangeDetectorRef, Component, DestroyRef, inject, type OnInit } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute } from '@angular/router';
import { Auth } from '../../core/auth/auth.service';
import { ProductService } from '../products/product.service';
import type { Product } from '../products/product.model';
import { ProductCardComponent } from '../products/product-card/product-card.component';
import { STOREFRONT_DEMO_PRODUCTS } from './storefront-demo.data';

@Component({
  selector: 'app-shop',
  standalone: true,
  imports: [ProductCardComponent],
  templateUrl: './shop.component.html',
  styleUrl: './shop.component.css',
})
export class ShopComponent implements OnInit {
  private auth = inject(Auth);
  private productsService = inject(ProductService);
  private cdr = inject(ChangeDetectorRef);
  private route = inject(ActivatedRoute);
  private destroyRef = inject(DestroyRef);
  private requestId = 0;
  demoMode = false;
  products: Product[] = [];
  loading = true;
  error = '';

  keyword = '';
  currentPage = 0;
  totalPages = 0;
  totalElements = 0;
  readonly pageSize = 12;

  ngOnInit() {
    this.destroyRef.onDestroy(() => this.requestId++);
    void this.auth.refresh().catch(() => null);
    this.route.queryParamMap.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(params => {
      this.keyword = params.get('keyword') || '';
      this.currentPage = 0;
      void this.loadProducts();
    });
  }

  async loadProducts() {
    const requestId = ++this.requestId;
    this.loading = true;
    this.error = '';
    this.cdr.markForCheck();

    try {
      if (this.demoMode) {
        const matches = STOREFRONT_DEMO_PRODUCTS.filter(product => product.name.toLocaleLowerCase().includes(this.keyword.trim().toLocaleLowerCase()));
        this.totalElements = matches.length;
        this.totalPages = Math.ceil(matches.length / this.pageSize);
        this.products = matches.slice(this.currentPage * this.pageSize, (this.currentPage + 1) * this.pageSize);
        return;
      }
      const result = await this.productsService.searchPublicProducts(
        this.keyword,
        this.currentPage,
        this.pageSize
      );
      if (requestId !== this.requestId) return;
      this.products = result.content;
      this.currentPage = result.number;
      this.totalPages = result.totalPages;
      this.totalElements = result.totalElements;
    } catch {
      if (requestId !== this.requestId) return;
      this.error = 'โหลดสินค้าไม่สำเร็จ กรุณาลองใหม่';
    } finally {
      if (requestId === this.requestId) {
        this.loading = false;
        this.cdr.markForCheck();
      }
    }
  }

  async setDemoMode(enabled: boolean) {
    this.demoMode = enabled;
    this.currentPage = 0;
    await this.loadProducts();
  }

  async changePage(page: number) {
    if (page < 0 || page >= this.totalPages || this.loading) {
      return;
    }

    this.currentPage = page;
    await this.loadProducts();
  }
}
