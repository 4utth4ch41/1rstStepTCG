
import {
  ChangeDetectorRef,
  Component,
  inject,
  type OnInit,
} from '@angular/core';
import { DatePipe, DecimalPipe } from '@angular/common';

import { AdminOrderService } from './admin-order.service';
import type {
  AdminOrderDetail,
  AdminOrderPage,
  OrderStatus,
} from './admin-order.model';

@Component({
  selector: 'app-admin-orders',
  standalone: true,
  imports: [DatePipe, DecimalPipe],
  templateUrl: './admin-orders.component.html',
  styleUrl: './admin-orders.component.css',
})
export class AdminOrdersComponent implements OnInit {
  private readonly orders = inject(AdminOrderService);
  private readonly cdr = inject(ChangeDetectorRef);

  page: AdminOrderPage | null = null;
  detail: AdminOrderDetail | null = null;

  loading = true;
  loadingDetail = false;

  error = '';
  detailError = '';

  currentPage = 0;
  readonly pageSize = 12;

  private listRequestId = 0;
  private detailRequestId = 0;

  async ngOnInit(): Promise<void> {
    await this.loadOrders(0);
  }

  async loadOrders(pageNumber: number): Promise<void> {
    const requestId = ++this.listRequestId;
    this.loading = true;
    this.error = '';

    try {
      const result = await this.orders.getOrders(
        pageNumber,
        this.pageSize
      );

      if (requestId !== this.listRequestId) return;

      this.page = result;
      this.currentPage = result.number;
    } catch (error) {
      if (requestId !== this.listRequestId) return;

      this.error = error instanceof Error
        ? error.message
        : 'โหลดคำสั่งซื้อไม่สำเร็จ';
    } finally {
      if (requestId === this.listRequestId) {
        this.loading = false;
        this.cdr.markForCheck();
      }
    }
  }

  async openDetail(id: number): Promise<void> {
    const requestId = ++this.detailRequestId;

    this.detail = null;
    this.detailError = '';
    this.loadingDetail = true;

    try {
      const result = await this.orders.getOrderById(id);

      if (requestId !== this.detailRequestId) return;

      this.detail = result;
    } catch (error) {
      if (requestId !== this.detailRequestId) return;

      this.detailError = error instanceof Error
        ? error.message
        : 'โหลดรายละเอียดคำสั่งซื้อไม่สำเร็จ';
    } finally {
      if (requestId === this.detailRequestId) {
        this.loadingDetail = false;
        this.cdr.markForCheck();
      }
    }
  }

  closeDetail(): void {
    ++this.detailRequestId;
    this.detail = null;
    this.detailError = '';
    this.loadingDetail = false;
  }

  nextPage(): void {
    if (
      !this.loading &&
      this.page &&
      this.currentPage + 1 < this.page.totalPages
    ) {
      void this.loadOrders(this.currentPage + 1);
    }
  }

  previousPage(): void {
    if (!this.loading && this.currentPage > 0) {
      void this.loadOrders(this.currentPage - 1);
    }
  }

  statusLabel(status: OrderStatus): string {
    const labels: Record<OrderStatus, string> = {
      PENDING_PAYMENT: 'รอชำระเงิน',
      PAYMENT_REVIEW: 'รอตรวจสอบการชำระเงิน',
      CANCELLED: 'ยกเลิก',
      EXPIRED: 'หมดเวลาชำระเงิน',
    };

    return labels[status];
  }

  statusClass(status: OrderStatus): string {
    switch (status) {
      case 'PENDING_PAYMENT':
        return 'pending';
      case 'PAYMENT_REVIEW':
        return 'review';
      case 'CANCELLED':
        return 'cancelled';
      case 'EXPIRED':
        return 'expired';
    }
  }
}
