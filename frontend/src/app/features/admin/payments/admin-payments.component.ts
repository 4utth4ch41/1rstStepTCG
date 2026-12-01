import {
  ChangeDetectorRef,
  Component,
  inject,
  ElementRef,
  ViewChild,
  type OnDestroy,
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
export class AdminPaymentsComponent implements OnInit, OnDestroy {
  private readonly service = inject(AdminPaymentService);
  private readonly cdr = inject(ChangeDetectorRef);

  page: AdminPaymentPage | null = null;
  detail: AdminPayment | null = null;

  currentPage = 0;
  readonly pageSize = 12;

  loading = true;
  loadingDetail = false;
  reviewLoading = false;
  reviewError = "";
  reviewSuccess = "";

  error = "";
  detailError = "";

  private listRequestId = 0;
  private detailRequestId = 0;
  private slipRequestId = 0;
  modalOpen = false;
  private destroyed = false;
  private returnFocus: HTMLElement | null = null;
  private scrollPosition = { x: 0, y: 0 };
  private bodyStyles: Record<string, string> | null = null;
  private rootOverflow = '';
  private dialogElement: HTMLDialogElement | null = null;

  @ViewChild('paymentDialog')
  set paymentDialog(ref: ElementRef<HTMLDialogElement> | undefined) {
    this.dialogElement = ref?.nativeElement ?? null;
    if (!ref) return;
    // Native modal dialog uses the top layer (above sidebar/header), makes the
    // background inert and traps keyboard focus without another dependency.
    queueMicrotask(() => {
      const dialog = ref.nativeElement;
      if (this.modalOpen && !this.destroyed && dialog.isConnected && !dialog.open) {
        dialog.showModal();
        dialog.querySelector<HTMLElement>('.modal-close')?.focus({ preventScroll: true });
      }
    });
  }

  private lockPage(): void {
    this.returnFocus = document.activeElement instanceof HTMLElement ? document.activeElement : null;
    this.scrollPosition = { x: window.scrollX, y: window.scrollY };
    const style = document.body.style;
    this.bodyStyles = {};
    for (const key of ['position', 'top', 'left', 'width', 'overflow', 'padding-right']) {
      this.bodyStyles[key] = style.getPropertyValue(key);
    }
    this.rootOverflow = document.documentElement.style.overflow;
    const gutter = Math.max(0, window.innerWidth - document.documentElement.clientWidth);
    style.paddingRight = `${parseFloat(getComputedStyle(document.body).paddingRight) + gutter}px`;
    style.position = 'fixed';
    style.top = `-${this.scrollPosition.y}px`;
    style.left = `-${this.scrollPosition.x}px`;
    style.width = '100%';
    style.overflow = 'hidden';
    document.documentElement.style.overflow = 'hidden';
  }

  private unlockPage(): void {
    if (!this.bodyStyles) return;
    for (const [key, value] of Object.entries(this.bodyStyles)) {
      if (value) document.body.style.setProperty(key, value);
      else document.body.style.removeProperty(key);
    }
    this.bodyStyles = null;
    document.documentElement.style.overflow = this.rootOverflow;
    window.scrollTo(this.scrollPosition.x, this.scrollPosition.y);
    if (!this.destroyed && this.returnFocus?.isConnected) this.returnFocus.focus({ preventScroll: true });
    this.returnFocus = null;
  }

  onDialogCancel(event: Event): void {
    event.preventDefault();
    this.closeDetail();
  }

  onDialogClick(event: MouseEvent): void {
    const dialog = event.currentTarget as HTMLDialogElement;
    if (event.target !== dialog) return;
    const rect = dialog.getBoundingClientRect();
    if (event.clientX < rect.left || event.clientX > rect.right || event.clientY < rect.top || event.clientY > rect.bottom) {
      this.closeDetail();
    }
  }

  ngOnDestroy(): void {
    this.destroyed = true;
    this.modalOpen = false;
    this.dialogElement?.close();
    ++this.listRequestId;
    ++this.detailRequestId;
    this.clearSlip();
    this.unlockPage();
  }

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
    if (this.reviewLoading || this.destroyed) return;
    if (!this.modalOpen) this.lockPage();
    this.modalOpen = true;

    this.clearSlip();
    this.detail = null;
    this.detailError = "";
    this.loadingDetail = true;
    this.reviewError = "";
    this.reviewSuccess = "";

    void this.loadSlip(id);
    this.cdr.markForCheck();
    await this.refreshDetail(id);
  }

  private async refreshDetail(id: number): Promise<void> {
    if (this.destroyed || !this.modalOpen) return;
    const requestId = ++this.detailRequestId;
    this.loadingDetail = true;
    this.detailError = '';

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
    if (this.reviewLoading) return;
    this.modalOpen = false;
    // Remove native inert/focus trap before restoring focus to the opener.
    this.dialogElement?.close();
    ++this.detailRequestId;
    this.detail = null;
    this.detailError = "";
    this.loadingDetail = false;
    this.clearSlip();
    this.unlockPage();
    this.cdr.markForCheck();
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
    const labels: Record<string, string> = {
      PENDING_REVIEW: "รอตรวจสอบ",
      APPROVED: "อนุมัติแล้ว",
      REJECTED: "ถูกปฏิเสธ",
    };

    return labels[status] ?? status;
  }

  orderStatusLabel(status: string): string {
    const labels: Record<string, string> = {
      PENDING_PAYMENT: "รอชำระเงิน",
      PAYMENT_REVIEW: "รอตรวจสอบการชำระเงิน",
      CANCELLED: "ยกเลิก",
      EXPIRED: "หมดเวลาชำระเงิน",
      PAYMENT_REJECTED: "หลักฐานถูกปฏิเสธ",
      PAID: "ชำระเงินสำเร็จ",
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

  async approvePayment(): Promise<void> {
    if (!this.detail || this.reviewLoading) return;

    if (this.detail.status !== "PENDING_REVIEW") return;

    const paymentId = this.detail.paymentId;

    const confirmed = window.confirm(
      `ยืนยันอนุมัติ Payment #${paymentId} ใช่หรือไม่?`,
    );

    if (!confirmed) return;

    this.reviewLoading = true;
    this.reviewError = "";
    this.reviewSuccess = "";

    try {
      const result = await this.service.approvePayment(paymentId);

      this.reviewSuccess = `อนุมัติ Payment #${result.paymentId} สำเร็จ`;

      await this.loadPayments(this.currentPage);
      await this.refreshDetail(paymentId);
    } catch (error) {
      this.reviewError =
        error instanceof Error
          ? error.message
          : "ไม่สามารถอนุมัติการชำระเงินได้";
    } finally {
      this.reviewLoading = false;
      this.cdr.markForCheck();
    }
  }

  async rejectPayment(): Promise<void> {
    if (!this.detail || this.reviewLoading) return;

    if (this.detail.status !== "PENDING_REVIEW") return;

    const paymentId = this.detail.paymentId;

    const reason = window.prompt(`ระบุเหตุผลที่ปฏิเสธ Payment #${paymentId}`);

    if (reason === null) return;

    const trimmedReason = reason.trim();

    if (!trimmedReason || trimmedReason.length > 1000) {
      this.reviewError = "กรุณาระบุเหตุผลความยาว 1–1,000 ตัวอักษร";
      return;
    }

    this.reviewLoading = true;
    this.reviewError = "";
    this.reviewSuccess = "";

    try {
      const result = await this.service.rejectPayment(paymentId, trimmedReason);

      this.reviewSuccess = `ปฏิเสธ Payment #${result.paymentId} สำเร็จ`;

      await this.loadPayments(this.currentPage);
      await this.refreshDetail(paymentId);
    } catch (error) {
      this.reviewError =
        error instanceof Error
          ? error.message
          : "ไม่สามารถปฏิเสธการชำระเงินได้";
    } finally {
      this.reviewLoading = false;
      this.cdr.markForCheck();
    }
  }
}
