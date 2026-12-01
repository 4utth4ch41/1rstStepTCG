import { Injectable, inject } from "@angular/core";
import { Auth } from "../../../core/auth/auth.service";

import type {
  AdminPayment,
  AdminPaymentPage,
  AdminPaymentReviewResponse,
} from "./admin-payment.model";

@Injectable({ providedIn: "root" })
export class AdminPaymentService {
  private readonly auth = inject(Auth);

  getPayments(page = 0, size = 12): Promise<AdminPaymentPage> {
    return this.auth.request<AdminPaymentPage>(
      `/admin/payments?page=${page}&size=${size}`,
    );
  }

  getPaymentById(id: number): Promise<AdminPayment> {
    return this.auth.request<AdminPayment>(`/admin/payments/${id}`);
  }

  getPaymentSlip(id: number): Promise<Blob> {
    return this.auth.requestBlob(`/admin/payments/${id}/slip`);
  }

  approvePayment(id: number): Promise<AdminPaymentReviewResponse> {
    return this.auth.mutate<AdminPaymentReviewResponse>(
      "PATCH",
      `/admin/payments/${id}/approve`,
    );
  }

  rejectPayment(
    id: number,
    reason: string,
  ): Promise<AdminPaymentReviewResponse> {
    return this.auth.mutate<AdminPaymentReviewResponse>(
      "PATCH",
      `/admin/payments/${id}/reject`,
      JSON.stringify({ reason }),
      "application/json",
    );
  }
}
