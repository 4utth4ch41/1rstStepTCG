import { Injectable, inject } from '@angular/core';
import { Auth } from '../../../core/auth/auth.service';

export type CustomerOrderStatus = 'PENDING_PAYMENT' | 'PAYMENT_REVIEW' | 'PAYMENT_REJECTED' | 'PAID' | 'CANCELLED' | 'EXPIRED';
export interface CustomerOrderSummary {
  id: number; status: CustomerOrderStatus; createdAt: string; expiresAt: string;
  totalQuantity: number; totalPrice: number;
}
export interface CustomerOrderPage {
  content: CustomerOrderSummary[]; totalElements: number; totalPages: number; number: number; size: number; serverTime: string;
}
export interface CustomerOrderDetail extends CustomerOrderSummary {
  idempotencyKey: string; recipient: string; phone: string; address: string; serverTime: string;
  items: { id: number; productId: number; name: string; description: string | null; imageUrl: string | null;
    unitPrice: number; quantity: number; subtotal: number }[];
}
@Injectable({ providedIn: 'root' })
export class CustomerOrderService {
  private readonly auth = inject(Auth);
  getOrders(page = 0, size = 12): Promise<CustomerOrderPage> {
    return this.auth.request(`/customer/orders?${new URLSearchParams({page: String(page), size: String(size)})}`);
  }
  getOrderById(id: number): Promise<CustomerOrderDetail> {
    return this.auth.request(`/customer/orders/${encodeURIComponent(String(id))}`);
  }
}
