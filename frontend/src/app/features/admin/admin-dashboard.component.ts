import { ChangeDetectorRef, Component, inject, type OnInit } from '@angular/core';
import { Auth } from '../../core/auth/auth.service';
import { DecimalPipe } from '@angular/common';
import { ProductService } from '../products/product.service';
import type { Product } from '../products/product.model';
import { ProductGalleryComponent } from '../products/product-gallery/product-gallery.component';
import { ProductFormComponent } from '../products/product-form/product-form.component';
import { ProductManagementComponent } from '../products/product-management/product-management.component';

@Component({
  selector: 'app-admin-dashboard',
  standalone: true,
  imports: [DecimalPipe, ProductFormComponent, ProductGalleryComponent, ProductManagementComponent],
  templateUrl: './admin-dashboard.component.html',
  styleUrl: './admin-dashboard.component.css',
})
export class AdminDashboardComponent implements OnInit {
  auth = inject(Auth);
  private cdr = inject(ChangeDetectorRef);
  customers: number | string = '…';
  error = '';

  private productService = inject(ProductService);
  products: Product[] = [];
  loading = true;
  busyProducts = new Set<number>();
  actionErrors: Record<number, string> = {};
  success = '';

  async ngOnInit() {
    try {
      const [dashboard, products] = await Promise.all([
        this.auth.request<{ customers: number }>('/admin/dashboard'),
        this.productService.getAdminProducts(),
      ]);

      this.customers = dashboard.customers;
      this.products = products;
    } catch {
      this.error = 'โหลดข้อมูลไม่สำเร็จ กรุณาลองใหม่';
    } finally {
      this.loading = false;
      this.cdr.markForCheck();
    }
  }

  onProductCreated(product: Product) {
    this.products = [...this.products, product];
  }

  onProductUpdated(product: Product) {
    this.products = this.products.map(current => current.id === product.id ? product : current);
    delete this.actionErrors[product.id];
    this.cdr.markForCheck();
  }

  async toggleStatus(product: Product) {
    if (this.busyProducts.has(product.id)) return;
    if (product.active && !window.confirm(`ปิดการขาย “${product.name}”? สินค้าจะถูกซ่อนจากหน้าร้าน แต่ยังอยู่ในระบบ`)) return;
    this.busyProducts.add(product.id);
    delete this.actionErrors[product.id];
    this.success = '';
    try {
      const updated = await this.productService.updateProductStatus(product.id, !product.active);
      this.onProductUpdated(updated);
      this.success = `${updated.active ? 'เปิด' : 'ปิด'}การขาย ${updated.name} เรียบร้อยแล้ว`;
    } catch (error) {
      this.actionErrors[product.id] = error instanceof Error ? error.message : 'เปลี่ยนสถานะไม่สำเร็จ กรุณาลองใหม่';
    } finally {
      this.busyProducts.delete(product.id);
      this.cdr.markForCheck();
    }
  }

}
