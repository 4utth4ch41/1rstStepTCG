import type { Routes } from "@angular/router";
import { authGuard } from "./core/auth/auth.guard";

export const routes: Routes = [
  // Authentication
  {
    path: "login",
    loadComponent: () =>
      import("./features/auth/login/login.component").then(
        (m) => m.LoginComponent,
      ),
  },

  // Storefront / Customer
  {
    path: "",
    loadComponent: () =>
      import("./layouts/store-layout/store-layout.component").then(
        (m) => m.StoreLayoutComponent,
      ),

    children: [
      { path: "", redirectTo: "login", pathMatch: "full" },

      {
        path: "shop",
        loadComponent: () =>
          import("./features/shop/shop.component").then((m) => m.ShopComponent),
      },

      {
        path: "products/:id",
        loadComponent: () =>
          import("./features/products/product-detail/product-detail.component").then(
            (m) => m.ProductDetailComponent,
          ),
      },

      {
        path: "my-orders",
        canActivate: [authGuard],
        data: { role: "CUSTOMER" },
        loadComponent: () =>
          import("./features/customer/orders/customer-orders.component").then(
            (m) => m.CustomerOrdersComponent,
          ),
      },

      {
        path: "dashboard",
        canActivate: [authGuard],
        data: { role: "CUSTOMER" },
        loadComponent: () =>
          import("./features/customer/customer-dashboard.component").then(
            (m) => m.CustomerDashboardComponent,
          ),
      },
    ],
  },

  // Admin Panel — separate from Storefront
  {
    path: "admin",
    canActivate: [authGuard],
    data: { role: "ADMIN" },

    loadComponent: () =>
      import("./layouts/admin-layout/admin-layout.component").then(
        (m) => m.AdminLayoutComponent,
      ),

    children: [
      {
        path: "",
        pathMatch: "full",
        redirectTo: "dashboard",
      },

      {
        path: "dashboard",
        loadComponent: () =>
          import("./features/admin/dashboard/admin-dashboard.component").then(
            (m) => m.AdminDashboardComponent,
          ),
      },

      {
        path: "products",
        loadComponent: () =>
          import("./features/admin/products/admin-products.component").then(
            (m) => m.AdminProductsComponent,
          ),
      },

      {
        path: "inventory",
        loadComponent: () =>
          import("./features/admin/inventory/admin-inventory.component").then(
            (m) => m.AdminInventoryComponent,
          ),
      },

      {
        path: "orders",
        loadComponent: () =>
          import("./features/admin/orders/admin-orders.component").then(
            (m) => m.AdminOrdersComponent,
          ),
      },

      {
        path: "payments",
        loadComponent: () =>
          import("./features/admin/payments/admin-payments.component").then(
            (m) => m.AdminPaymentsComponent,
          ),
      },

      {
        path: "cart",
        canActivate: [authGuard],
        data: { role: "CUSTOMER" },
        loadComponent: () =>
          import("./features/cart/cart/cart").then((m) => m.Cart),
      },
      
    ],
  },

  { path: "**", redirectTo: "login" },
];
