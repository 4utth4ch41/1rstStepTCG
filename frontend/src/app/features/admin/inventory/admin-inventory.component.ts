
import {
  ChangeDetectorRef,
  Component,
  inject,
  type OnInit,
} from '@angular/core';
import { RouterLink } from '@angular/router';

import { ProductService } from '../../products/product.service';
import type { Product } from '../../products/product.model';

@Component({
  selector: 'app-admin-inventory',
  standalone: true,
  imports: [RouterLink],
  templateUrl: './admin-inventory.component.html',
  styleUrl: './admin-inventory.component.css',
})
export class AdminInventoryComponent implements OnInit {
  private readonly productService = inject(ProductService);
  private readonly cdr = inject(ChangeDetectorRef);

  products: Product[] = [];
  loading = true;
  error = '';
  searchTerm = '';

  readonly lowStockThreshold = 5;

  async ngOnInit(): Promise<void> {
    await this.loadInventory();
  }

  async loadInventory(): Promise<void> {
    this.loading = true;
    this.error = '';

    try {
      this.products = await this.productService.getAdminProducts();
    } catch (error) {
      this.error = error instanceof Error
        ? error.message
        : 'โหลดข้อมูลคลังสินค้าไม่สำเร็จ';
    } finally {
      this.loading = false;
      this.cdr.markForCheck();
    }
  }

  get lowStockCount(): number {
    return this.products.filter(
      product => product.stock > 0 &&
        product.stock <= this.lowStockThreshold
    ).length;
  }

  get outOfStockCount(): number {
    return this.products.filter(
      product => product.stock === 0
    ).length;
  }

  get filteredProducts(): Product[] {
    const query = this.searchTerm.trim().toLowerCase();

    if (!query) return this.products;

    return this.products.filter(product =>
      product.name.toLowerCase().includes(query) ||
      String(product.id).includes(query)
    );
  }

  stockStatus(stock: number): string {
    if (stock === 0) return 'สินค้าหมด';
    if (stock <= this.lowStockThreshold) return 'สต็อกต่ำ';
    return 'ปกติ';
  }
}
