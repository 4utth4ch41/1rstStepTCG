import { ChangeDetectorRef, Component, inject, type OnInit } from '@angular/core';
import { DecimalPipe } from '@angular/common';
import { Router, RouterLink } from '@angular/router';
import { Auth } from '../../core/auth/auth.service';
import { ProductService } from '../products/product.service';
import type { Product } from '../products/product.model';
import { ProductGalleryComponent } from '../products/product-gallery/product-gallery.component';

@Component({
  selector: 'app-shop',
  standalone: true,
  imports: [DecimalPipe, ProductGalleryComponent, RouterLink],
  templateUrl: './shop.component.html',
  styleUrl: './shop.component.css',
})
export class ShopComponent implements OnInit {
  private auth = inject(Auth);
  private productsService = inject(ProductService);
  private cdr = inject(ChangeDetectorRef);
  private router = inject(Router);
  products: Product[] = [];
  loading = true;
  error = '';

  keyword = '';
  currentPage = 0;
  totalPages = 0;
  totalElements = 0;
  readonly pageSize = 12;

  openProduct(event: MouseEvent, id: number) {
    // Gallery buttons and real links retain their own mouse/keyboard behavior.
    if (event.target instanceof Element && event.target.closest('button, a')) return;
    void this.router.navigate(['/products', id]);
  }

  async ngOnInit() {
    void this.auth.refresh().catch(() => null);
    await this.loadProducts();
  }

  async loadProducts() {
    this.loading = true;
    this.error = '';
    this.cdr.markForCheck();

    try {
      const result = await this.productsService.searchPublicProducts(
        this.keyword,
        this.currentPage,
        this.pageSize
      );

      this.products = result.content;
      this.currentPage = result.number;
      this.totalPages = result.totalPages;
      this.totalElements = result.totalElements;
    } catch {
      this.error = 'โหลดสินค้าไม่สำเร็จ กรุณาลองใหม่';
    } finally {
      this.loading = false;
      this.cdr.markForCheck();
    }
  }

  async search(value: string) {
    this.keyword = value;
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
