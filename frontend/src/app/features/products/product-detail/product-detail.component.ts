import { Component, DestroyRef, inject, signal } from '@angular/core';
import { DecimalPipe } from '@angular/common';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ProductDetailError, ProductService } from '../product.service';
import type { Product } from '../product.model';
import { ProductGalleryComponent } from '../product-gallery/product-gallery.component';

@Component({
  selector: 'app-product-detail',
  standalone: true,
  imports: [DecimalPipe, RouterLink, ProductGalleryComponent],
  templateUrl: './product-detail.component.html',
  styleUrl: './product-detail.component.css',
})
export class ProductDetailComponent {
  private route = inject(ActivatedRoute);
  private service = inject(ProductService);
  private destroyRef = inject(DestroyRef);
  private requestId = 0;

  product = signal<Product | null>(null);
  loading = signal(true);
  notFound = signal(false);
  error = signal('');

  constructor() {
    this.destroyRef.onDestroy(() => { this.requestId++; });
    this.route.paramMap.pipe(takeUntilDestroyed()).subscribe(params => {
      void this.load(params.get('id'));
    });
  }

  retry() { void this.load(this.route.snapshot.paramMap.get('id')); }

  private async load(rawId: string | null) {
    const requestId = ++this.requestId;
    this.product.set(null);
    this.error.set('');
    this.notFound.set(false);
    this.loading.set(true);
    const id = Number(rawId);
    if (!rawId || !/^\d+$/.test(rawId) || !Number.isSafeInteger(id) || id <= 0) {
      this.notFound.set(true);
      this.loading.set(false);
      return;
    }
    try {
      const product = await this.service.getProductById(id);
      if (requestId !== this.requestId) return;
      this.product.set(product);
    } catch (error) {
      if (requestId !== this.requestId) return;
      if (error instanceof ProductDetailError && error.status === 404) {
        this.notFound.set(true);
      } else {
        this.error.set('โหลดรายละเอียดสินค้าไม่สำเร็จ กรุณาลองใหม่');
      }
    } finally {
      if (requestId === this.requestId) this.loading.set(false);
    }
  }
}
