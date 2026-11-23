import { Injectable, inject } from '@angular/core';

import { Auth } from '../../core/auth/auth.service';
import type {
  Product,
  ProductPage,
  CreateProductInput,
} from './product.model';

export class ProductDetailError extends Error {
  constructor(readonly status: number) {
    super('โหลดรายละเอียดสินค้าไม่สำเร็จ');
  }
}

@Injectable({
  providedIn: 'root',
})
export class ProductService {
  private auth = inject(Auth);

  getPublicProducts(): Promise<Product[]> {
    return this.auth.request<Product[]>('/products');
  }

  async getProductById(id: number): Promise<Product> {
    // Preserve the HTTP status for the detail page without changing Auth's contract.
    const response = await fetch(`/api/products/${encodeURIComponent(String(id))}`, {
      credentials: 'same-origin',
    });
    if (!response.ok) throw new ProductDetailError(response.status);
    return response.json();
  }

  searchPublicProducts(
    keyword: string = '',
    page: number = 0,
    size: number = 12
  ): Promise<ProductPage> {
    const params = new URLSearchParams({
      keyword,
      page: String(page),
      size: String(size),
    });

    return this.auth.request<ProductPage>(
      `/products/search?${params.toString()}`
    );
  }

  getAdminProducts(): Promise<Product[]> {
    return this.auth.request<Product[]>('/admin/products');
  }

  createProduct(input: CreateProductInput, images: File[] = []): Promise<Product> {
    const body = new FormData();
    body.append('product', new Blob([JSON.stringify(input)], { type: 'application/json' }));
    images.forEach(image => body.append('images', image));
    // The browser sets the multipart boundary; do not supply Content-Type manually.
    return this.auth.post<Product>('/admin/products', body);
  }
}
