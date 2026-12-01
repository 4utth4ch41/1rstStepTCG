import { Injectable, inject } from "@angular/core";
import { Auth } from "../../core/auth/auth.service";

export interface CartItem {
  id: number;
  productId: number;
  name: string;
  unitPrice: number;
  quantity: number;
  subtotal: number;
  stock: number;
  active: boolean;
  available: boolean;
  imageUrls: string[];
}

export interface CartResponse {
  items: CartItem[];
  totalQuantity: number;
  totalPrice: number;
}

@Injectable({
  providedIn: "root",
})
export class CartService {
  private readonly auth = inject(Auth);

  // อ่านรายการสินค้าในตะกร้า
  getCart(): Promise<CartResponse> {
    return this.auth.request<CartResponse>("/customer/cart");
  }

  // เพิ่มสินค้าลงตะกร้า
  addItem(productId: number, quantity = 1): Promise<CartResponse> {
    return this.auth.mutate<CartResponse>(
      "POST",
      "/customer/cart/items",
      JSON.stringify({ productId, quantity }),
      "application/json",
    );
  }

  // เปลี่ยนจำนวนสินค้า
  updateItem(itemId: number, quantity: number): Promise<CartResponse> {
    return this.auth.mutate<CartResponse>(
      "PATCH",
      `/customer/cart/items/${itemId}`,
      JSON.stringify({ quantity }),
      "application/json",
    );
  }

  // ลบสินค้าหนึ่งรายการ
  removeItem(itemId: number): Promise<CartResponse> {
    return this.auth.mutate<CartResponse>(
      "DELETE",
      `/customer/cart/items/${itemId}`,
    );
  }

  // ล้างตะกร้า
  clearCart(): Promise<CartResponse> {
    return this.auth.mutate<CartResponse>("DELETE", "/customer/cart/items");
  }
}
