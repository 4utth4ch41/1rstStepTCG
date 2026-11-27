import {
  ChangeDetectorRef,
  Component,
  inject,
  type OnInit,
} from "@angular/core";
import { DecimalPipe , SlicePipe } from "@angular/common";

import { ProductService } from "../../products/product.service";
import type { Product } from "../../products/product.model";
import { ProductGalleryComponent } from "../../products/product-gallery/product-gallery.component";
import { ProductFormComponent } from "../../products/product-form/product-form.component";
import { ProductManagementComponent } from "../../products/product-management/product-management.component";

@Component({
  selector: "app-admin-products",
  standalone: true,
  imports: [
    DecimalPipe,
    SlicePipe,
    ProductGalleryComponent,
    ProductFormComponent,
    ProductManagementComponent,
  ],
  templateUrl: "./admin-products.component.html",
  styleUrl: "./admin-products.component.css",
})
export class AdminProductsComponent implements OnInit {
  private readonly productService = inject(ProductService);
  private readonly cdr = inject(ChangeDetectorRef);

  products: Product[] = [];
  loading = true;
  error = "";
  success = "";

  busyProducts = new Set<number>();
  actionErrors: Record<number, string> = {};

  async ngOnInit(): Promise<void> {
    await this.loadProducts();
  }

  async loadProducts(): Promise<void> {
    this.loading = true;
    this.error = "";

    try {
      this.products = await this.productService.getAdminProducts();
    } catch (error) {
      this.error =
        error instanceof Error ? error.message : "โหลดรายการสินค้าไม่สำเร็จ";
    } finally {
      this.loading = false;
      this.cdr.markForCheck();
    }
  }

  onProductCreated(product: Product): void {
    this.products = [...this.products, product];
    this.success = `เพิ่มสินค้า ${product.name} เรียบร้อยแล้ว`;
    this.cdr.markForCheck();
  }

  onProductUpdated(product: Product): void {
    this.products = this.products.map((current) =>
      current.id === product.id ? product : current,
    );

    delete this.actionErrors[product.id];
    this.cdr.markForCheck();
  }

  async toggleStatus(product: Product): Promise<void> {
    if (this.busyProducts.has(product.id)) return;

    if (
      product.active &&
      !window.confirm(
        `ปิดการขาย “${product.name}”? สินค้าจะถูกซ่อนจากหน้าร้าน แต่ยังอยู่ในระบบ`,
      )
    ) {
      return;
    }

    this.busyProducts.add(product.id);
    delete this.actionErrors[product.id];
    this.success = "";

    try {
      const updated = await this.productService.updateProductStatus(
        product.id,
        !product.active,
      );

      this.onProductUpdated(updated);

      this.success = `${updated.active ? "เปิด" : "ปิด"}การขาย ${updated.name} เรียบร้อยแล้ว`;
    } catch (error) {
      this.actionErrors[product.id] =
        error instanceof Error
          ? error.message
          : "เปลี่ยนสถานะไม่สำเร็จ กรุณาลองใหม่";
    } finally {
      this.busyProducts.delete(product.id);
      this.cdr.markForCheck();
    }
  }
  get activeCount(): number {
    return this.products.filter((product) => product.active).length;
  }
}
