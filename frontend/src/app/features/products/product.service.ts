import { Injectable, inject } from '@angular/core';

import { Auth } from '../../core/auth/auth.service';
import type {
  Product,
  ProductPage,
  CreateProductInput,
  UpdateProductInput,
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

  getAdminProductById(id: number): Promise<Product> {
    return this.auth.request<Product>(`/admin/products/${id}`);
  }

  updateProduct(id: number, input: UpdateProductInput): Promise<Product> {
    return this.auth.mutate<Product>('PUT', `/admin/products/${id}`, JSON.stringify(input), 'application/json');
  }

  updateProductStatus(id: number, active: boolean): Promise<Product> {
    return this.auth.mutate<Product>('PATCH', `/admin/products/${id}/status`, JSON.stringify({ active }), 'application/json');
  }

  addProductImages(id: number, images: File[]): Promise<Product> {
    const body = new FormData();
    images.forEach(image => body.append('images', image));
    return this.auth.post<Product>(`/admin/products/${id}/images`, body);
  }

  removeProductImage(id: number, url: string): Promise<Product> {
    // Only accept the local image URL contract, never arbitrary paths or remote URLs.
    const match = /^\/api\/product-images\/([a-f0-9-]{36}\.(?:jpg|png))$/.exec(url);
    if (!match) return Promise.reject(new Error('URL รูปสินค้าไม่ถูกต้อง'));
    return this.auth.mutate<Product>('DELETE', `/admin/products/${id}/images/${encodeURIComponent(match[1])}`);
  }

  createProduct(input: CreateProductInput, images: File[] = []): Promise<Product> {
    const body = new FormData();
    body.append('product', new Blob([JSON.stringify(input)], { type: 'application/json' }));
    images.forEach(image => body.append('images', image));
    // The browser sets the multipart boundary; do not supply Content-Type manually.
    return this.auth.post<Product>('/admin/products', body);
  }
}
