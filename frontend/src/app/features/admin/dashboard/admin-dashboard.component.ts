import {
  ChangeDetectorRef,
  Component,
  inject,
  type OnInit,
} from "@angular/core";
import { RouterLink } from "@angular/router";

import { Auth } from "../../../core/auth/auth.service";
import { ProductService } from "../../products/product.service";

@Component({
  selector: "app-admin-dashboard",
  standalone: true,
  imports: [RouterLink],
  templateUrl: "./admin-dashboard.component.html",
  styleUrl: "./admin-dashboard.component.css",
})
export class AdminDashboardComponent implements OnInit {
  private readonly auth = inject(Auth);
  private readonly productService = inject(ProductService);
  private readonly cdr = inject(ChangeDetectorRef);

  customers: number | string = "…";
  productCount: number | string = "…";
  dashboardError = "";
  productError = "";

  async ngOnInit(): Promise<void> {
    const [dashboardResult, productsResult] = await Promise.allSettled([
      this.auth.request<{ customers: number }>("/admin/dashboard"),
      this.productService.getAdminProducts(),
    ]);

    if (dashboardResult.status === "fulfilled") {
      this.customers = dashboardResult.value.customers;
    } else {
      this.customers = "—";
      this.dashboardError = "โหลดจำนวนสมาชิกไม่สำเร็จ";
    }

    if (productsResult.status === "fulfilled") {
      this.productCount = productsResult.value.length;
    } else {
      this.productCount = "—";
      this.productError = "โหลดจำนวนสินค้าไม่สำเร็จ";
    }

    this.cdr.markForCheck();
  }
}
