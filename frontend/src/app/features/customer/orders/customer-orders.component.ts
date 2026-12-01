import {
  ChangeDetectorRef,
  Component,
  inject,
  type OnInit,
  type OnDestroy,
} from "@angular/core";
import { FormsModule } from '@angular/forms';
import { CustomerPaymentService } from '../payments/customer-payment.service';
import { DatePipe, DecimalPipe } from "@angular/common";

import {
  CustomerOrderService,
  type CustomerOrderPage,
  type CustomerOrderDetail,
} from "./customer-order.service";

@Component({
  selector: "app-customer-orders",
  standalone: true,
  imports: [DatePipe, DecimalPipe, FormsModule],
  templateUrl: "./customer-orders.component.html",
  styleUrl: "./customer-orders.component.css",
})
export class CustomerOrdersComponent implements OnInit, OnDestroy {
  private readonly orderService = inject(CustomerOrderService);
  private readonly cdr = inject(ChangeDetectorRef);

  private readonly paymentService = inject(CustomerPaymentService);
  private listRequest = 0;
  private detailRequest = 0;
  private destroyed = false;
  private receivedAt = 0;
  private timer: ReturnType<typeof setInterval> | undefined;
  detail: CustomerOrderDetail | null = null;
  detailLoading = false;
  detailError = '';
  paymentError = '';
  paymentSuccess = '';
  submitting = false;
  amount = '';
  transferTime = '';
  slip: File | null = null;
  slipPreview: string | null = null;
  fileVersion = 0;

  ngOnDestroy(): void {
    this.destroyed = true;
    ++this.listRequest; ++this.detailRequest;
    clearInterval(this.timer);
    this.clearSlip();
  }

  private clearSlip(): void {
    if (this.slipPreview) URL.revokeObjectURL(this.slipPreview);
    this.slipPreview = null;
    this.slip = null;
    this.fileVersion++;
  }

  private serverNow(): number {
    return this.detail ? Date.parse(this.detail.serverTime) + performance.now() - this.receivedAt : NaN;
  }

  get canSubmit(): boolean {
    return !!this.detail && ['PENDING_PAYMENT', 'PAYMENT_REJECTED'].includes(this.detail.status)
      && this.serverNow() < Date.parse(this.detail.expiresAt);
  }

  async openDetail(id: number, afterPayment = false): Promise<void> {
    if (this.submitting && !afterPayment || this.destroyed) return;
    const request = ++this.detailRequest;
    this.detailLoading = true;
    this.detailError = '';
    if (!afterPayment) {
      this.detail = null;
      this.paymentError = ''; this.paymentSuccess = '';
      this.transferTime = ''; this.clearSlip();
    }
    this.cdr.markForCheck();
    try {
      const detail = await this.orderService.getOrderById(id);
      if (request !== this.detailRequest || this.destroyed) return;
      this.detail = detail;
      this.receivedAt = performance.now();
      this.amount = detail.totalPrice.toFixed(2);
    } catch (error) {
      if (request === this.detailRequest && !this.destroyed) this.detailError = error instanceof Error ? error.message : 'โหลดรายละเอียดไม่สำเร็จ';
    } finally {
      if (request === this.detailRequest && !this.destroyed) {
        this.detailLoading = false; this.cdr.markForCheck();
      }
    }
  }

  closeDetail(): void {
    if (this.submitting) return;
    ++this.detailRequest;
    this.detail = null; this.detailLoading = false; this.detailError = '';
    this.paymentError = ''; this.paymentSuccess = ''; this.clearSlip();
  }

  selectSlip(event: Event): void {
    const input = event.target as HTMLInputElement;
    const file = input.files?.[0];
    this.clearSlip(); this.paymentError = '';
    if (!file) return;
    if (!['image/jpeg', 'image/png'].includes(file.type) || file.size === 0 || file.size > 5 * 1024 * 1024) {
      this.paymentError = 'ใช้รูป JPEG/PNG ขนาดมากกว่า 0 และไม่เกิน 5 MB';
      input.value = ''; return;
    }
    this.slip = file;
    this.slipPreview = URL.createObjectURL(file);
  }

  async submitPayment(): Promise<void> {
    if (this.submitting || !this.detail || this.detailLoading) return;
    this.paymentError = ''; this.paymentSuccess = '';
    const time = new Date(this.transferTime);
    if (!this.canSubmit) { this.paymentError = 'คำสั่งซื้อนี้ไม่อยู่ในช่วงที่ส่งหลักฐานได้ กรุณาโหลดรายละเอียดใหม่'; return; }
    if (!/^\d+(\.\d{1,2})?$/.test(this.amount) || Number(this.amount) !== this.detail.totalPrice) {
      this.paymentError = 'จำนวนเงินต้องตรงกับยอดคำสั่งซื้อและมีทศนิยมไม่เกิน 2 ตำแหน่ง'; return;
    }
    if (!this.transferTime || !Number.isFinite(time.getTime()) || time.getTime() > this.serverNow()) {
      this.paymentError = 'กรุณาระบุเวลาโอนที่ไม่อยู่ในอนาคต'; return;
    }
    if (!this.slip) { this.paymentError = 'กรุณาเลือกรูปสลิป'; return; }
    const id = this.detail.id;
    this.submitting = true; this.cdr.markForCheck();
    try {
      const payment = await this.paymentService.submitPayment(id, this.amount, time.toISOString(), this.slip);
      if (this.destroyed) return;
      this.paymentSuccess = `ส่งหลักฐาน Payment #${payment.id} สำเร็จ รอผู้ดูแลตรวจสอบ`;
      this.detail = { ...this.detail, status: payment.orderStatus, serverTime: payment.serverTime, expiresAt: payment.expiresAt };
      this.receivedAt = performance.now();
      this.clearSlip(); this.transferTime = '';
      await Promise.all([this.loadOrders(this.currentPage), this.openDetail(id, true)]);
    } catch (error) {
      if (!this.destroyed) this.paymentError = error instanceof Error ? error.message : 'ส่งหลักฐานไม่สำเร็จ กรุณาลองใหม่';
    } finally {
      this.submitting = false;
      if (!this.destroyed) this.cdr.markForCheck();
    }
  }

  orders: CustomerOrderPage | null = null;
  loading = false;
  error = "";

  currentPage = 0;
  readonly pageSize = 12;

  async ngOnInit(): Promise<void> {
    this.timer = setInterval(() => this.cdr.markForCheck(), 1000);
    await this.loadOrders(0);
  }

  async loadOrders(page: number): Promise<void> {
    const request = ++this.listRequest;
    this.loading = true;
    this.error = "";

    try {
      const result = await this.orderService.getOrders(page, this.pageSize);

      if (request !== this.listRequest || this.destroyed) return;
      this.orders = result;
      this.currentPage = result.number;
    } catch {
      if (request !== this.listRequest || this.destroyed) return;
      this.error = "ไม่สามารถโหลดรายการคำสั่งซื้อได้";
    } finally {
      if (request === this.listRequest && !this.destroyed) {
        this.loading = false;
        this.cdr.markForCheck();
      }
    }
  }

  nextPage(): void {
    if (
      !this.loading &&
      this.orders &&
      this.currentPage + 1 < this.orders.totalPages
    ) {
      void this.loadOrders(this.currentPage + 1);
    }
  }

  previousPage(): void {
    if (!this.loading && this.currentPage > 0) {
      void this.loadOrders(this.currentPage - 1);
    }
  }

  statusLabel(status: string): string {
    const labels: Record<string, string> = {
      PENDING_PAYMENT: "รอชำระเงิน",
      PENDING_REVIEW: "รอตรวจสอบสลิป",
      PAYMENT_REVIEW: "รอตรวจสอบสลิป",
      PAYMENT_REJECTED: "สลิปถูกปฏิเสธ",
      PAID: "ชำระเงินแล้ว",
      CANCELLED: "ยกเลิกคำสั่งซื้อ",
      EXPIRED: "หมดเวลาชำระเงิน",
    };

    return labels[status] ?? status;
  }
}
