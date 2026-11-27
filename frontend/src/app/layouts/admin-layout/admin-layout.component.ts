import { Component, inject } from "@angular/core";
import { RouterLink, RouterLinkActive, RouterOutlet } from "@angular/router";
import { ThemeService } from "../../core/theme/theme.service";

@Component({
  selector: "app-admin-layout",
  standalone: true,
  imports: [RouterLink, RouterLinkActive, RouterOutlet],
  templateUrl: "./admin-layout.component.html",
  styleUrl: "./admin-layout.component.css",
})
export class AdminLayoutComponent {
  readonly themeService = inject(ThemeService);

  readonly menuItems = [
    { label: "Dashboard", path: "/admin/dashboard" },
    { label: "จัดการสินค้า", path: "/admin/products" },
    { label: "คลังสินค้า", path: "/admin/inventory" },
    { label: "คำสั่งซื้อ", path: "/admin/orders" },
    { label: "ตรวจสอบการชำระเงิน", path: "/admin/payments" },
    { label: "จัดการจัดส่ง", path: "/admin/shipping" },
    { label: "คำร้องและคืนเงิน", path: "/admin/claims" },
    { label: "รายงาน", path: "/admin/reports" },
  ];

  toggleTheme(): void {
    this.themeService.toggle();
  }
}
