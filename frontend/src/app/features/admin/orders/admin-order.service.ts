
import { inject, Injectable } from '@angular/core';
import { Auth } from '../../../core/auth/auth.service';

import type {
  AdminOrderDetail,
  AdminOrderPage,
} from './admin-order.model';

@Injectable({ providedIn: 'root' })
export class AdminOrderService {
  private readonly auth = inject(Auth);

  getOrders(
    page = 0,
    size = 12
  ): Promise<AdminOrderPage> {
    return this.auth.request<AdminOrderPage>(
      `/admin/orders?page=${page}&size=${size}`
    );
  }

  getOrderById(id: number): Promise<AdminOrderDetail> {
    return this.auth.request<AdminOrderDetail>(
      `/admin/orders/${id}`
    );
  }
}
