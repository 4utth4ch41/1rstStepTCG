import {
  ChangeDetectorRef,
  Component,
  inject,
  type OnInit,
} from "@angular/core";
import { DatePipe, DecimalPipe } from "@angular/common";

import { AdminPaymentService } from "./admin-payment.service";
import type { AdminPayment, AdminPaymentPage } from "./admin-payment.model";

@Component({
  selector: "app-admin-payments",
  standalone: true,
  imports: [DatePipe, DecimalPipe],
  templateUrl: "./admin-payments.component.html",
  styleUrl: "./admin-payments.component.css",
})
export class AdminPaymentsComponent implements OnInit {
  private readonly service = inject(AdminPaymentService);
  private readonly cdr = inject(ChangeDetectorRef);

  page: AdminPaymentPage | null = null;
  detail: AdminPayment | null = null;

  currentPage = 0;
  readonly pageSize = 12;

  loading = true;
  loadingDetail = false;

  error = "";
  detailError = "";

  private listRequestId = 0;
  private detailRequestId = 0;
  private slipRequestId = 0;

  async ngOnInit(): Promise<void> {
    await this.loadPayments(0);
  }

  async loadPayments(pageNumber: number): Promise<void> {
    const requestId = ++this.listRequestId;

    this.loading = true;
    this.error = "";

    try {
      const result = await this.service.getPayments(pageNumber, this.pageSize);

      if (requestId !== this.listRequestId) return;

      this.page = result;
      this.currentPage = result.number;
    } catch (error) {
      if (requestId !== this.listRequestId) return;

      this.error =
        error instanceof Error
          ? error.message
          : "โหลดข้อมูลการชำระเงินไม่สำเร็จ";
    } finally {
      if (requestId === this.listRequestId) {
        this.loading = false;
        this.cdr.markForCheck();
      }
    }
  }

  async openDetail(id: number): Promise<void> {
    const requestId = ++this.detailRequestId;

    this.clearSlip();
    this.detail = null;
    this.detailError = "";
    this.loadingDetail = true;

    void this.loadSlip(id);

    try {
      const result = await this.service.getPaymentById(id);

      if (requestId !== this.detailRequestId) return;

      this.detail = result;
    } catch (error) {
      if (requestId !== this.detailRequestId) return;

      this.detailError =
        error instanceof Error
          ? error.message
          : "โหลดรายละเอียดการชำระเงินไม่สำเร็จ";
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
    this.detailError = "";
    this.loadingDetail = false;
    this.clearSlip();
  }

  nextPage(): void {
    if (
      !this.loading &&
      this.page &&
      this.currentPage + 1 < this.page.totalPages
    ) {
      void this.loadPayments(this.currentPage + 1);
    }
  }

  previousPage(): void {
    if (!this.loading && this.currentPage > 0) {
      void this.loadPayments(this.currentPage - 1);
    }
  }

  paymentStatusLabel(status: string): string {
    return status === "PENDING_REVIEW" ? "รอตรวจสอบ" : status;
  }

  orderStatusLabel(status: string): string {
    const labels: Record<string, string> = {
      PENDING_PAYMENT: "รอชำระเงิน",
      PAYMENT_REVIEW: "รอตรวจสอบการชำระเงิน",
      CANCELLED: "ยกเลิก",
      EXPIRED: "หมดเวลาชำระเงิน",
    };

    return labels[status] ?? status;
  }

  slipUrl: string | null = null;
  slipLoading = false;
  slipError = "";

  async loadSlip(paymentId: number): Promise<void> {
    this.clearSlip();
    const requestId = ++this.slipRequestId;

    this.slipLoading = true;

    try {
      const blob = await this.service.getPaymentSlip(paymentId);

      if (requestId !== this.slipRequestId) return;

      if (!["image/jpeg", "image/png"].includes(blob.type)) {
        throw new Error("ไฟล์สลิปไม่ใช่รูปภาพที่รองรับ");
      }

      this.slipUrl = URL.createObjectURL(blob);
    } catch (error) {
      if (requestId !== this.slipRequestId) return;

      this.slipError =
        error instanceof Error ? error.message : "โหลดสลิปไม่สำเร็จ";
    } finally {
      if (requestId === this.slipRequestId) {
        this.slipLoading = false;
        this.cdr.markForCheck();
      }
    }
  }

  clearSlip(): void {
    ++this.slipRequestId;

    if (this.slipUrl) {
      URL.revokeObjectURL(this.slipUrl);
      this.slipUrl = null;
    }

    this.slipError = "";
    this.slipLoading = false;
  }
}
