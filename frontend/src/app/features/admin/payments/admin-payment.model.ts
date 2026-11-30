
export interface AdminPayment {
  paymentId: number;
  orderId: number;
  status: string;
  orderStatus: string;
  amount: number;
  transferTime: string;
  submittedAt: string;
  expiresAt: string;
}

export interface AdminPaymentPage {
  content: AdminPayment[];
  totalElements: number;
  totalPages: number;
  number: number;
  size: number;
}
