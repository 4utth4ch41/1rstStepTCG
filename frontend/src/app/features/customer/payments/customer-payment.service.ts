import { Injectable, inject } from '@angular/core';
import { Auth } from '../../../core/auth/auth.service';
import type { CustomerOrderStatus } from '../orders/customer-order.service';

export interface CustomerPaymentResponse {
  id: number; orderId: number; status: 'PENDING_REVIEW' | 'APPROVED' | 'REJECTED'; orderStatus: CustomerOrderStatus;
  amount: number; transferTime: string; submittedAt: string; expiresAt: string; serverTime: string;
  hasSlip: boolean; slipContentType: string;
}
@Injectable({ providedIn: 'root' })
export class CustomerPaymentService {
  private readonly auth = inject(Auth);
  submitPayment(orderId: number, amount: string, transferTime: string, slip: File): Promise<CustomerPaymentResponse> {
    const body = new FormData();
    body.append('slip', slip);
    body.append('amount', amount);
    body.append('transferTime', transferTime);
    // Browser supplies the multipart boundary. Auth handles session and CSRF.
    return this.auth.post(`/customer/orders/${encodeURIComponent(String(orderId))}/payment`, body);
  }
}
