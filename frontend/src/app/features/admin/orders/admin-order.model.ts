export type OrderStatus =
  | "PENDING_PAYMENT"
  | "PAYMENT_REVIEW"
  | "CANCELLED"
  | "EXPIRED";

export interface AdminOrderSummary {
  id: number;
  status: OrderStatus;
  createdAt: string;
  expiresAt: string;
  totalQuantity: number;
  totalPrice: number;
}

export interface AdminOrderPage {
  content: AdminOrderSummary[];
  totalElements: number;
  totalPages: number;
  number: number;
  size: number;
  serverTime: string;
}

export interface AdminOrderItem {
  id: number;
  productId: number;
  name: string;
  description: string;
  imageUrl: string | null;
  unitPrice: number;
  quantity: number;
  subtotal: number;
}

export interface AdminOrderDetail {
  id: number;
  idempotencyKey: string;
  status: OrderStatus;
  recipient: string;
  phone: string;
  address: string;
  createdAt: string;
  expiresAt: string;
  serverTime: string;
  totalQuantity: number;
  totalPrice: number;
  items: AdminOrderItem[];
}
