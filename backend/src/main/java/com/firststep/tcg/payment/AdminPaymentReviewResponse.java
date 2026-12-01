package com.firststep.tcg.payment;

import com.firststep.tcg.order.OrderStatus;
import java.time.Instant;

public record AdminPaymentReviewResponse(Long paymentId, Long orderId, PaymentStatus status,
        OrderStatus orderStatus, Instant reviewedAt, Long reviewedByAccountId, String rejectionReason) { }
