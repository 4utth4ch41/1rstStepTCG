package com.firststep.tcg.payment;

import com.firststep.tcg.order.Order;
import com.firststep.tcg.order.OrderStatus;
import java.math.BigDecimal;
import java.time.Instant;

/** Deliberately no slip filename, filesystem path, binary data or public URL. */
public record PaymentResponse(Long id, Long orderId, PaymentStatus status, OrderStatus orderStatus,
        BigDecimal amount, Instant transferTime, Instant submittedAt, Instant expiresAt, Instant serverTime,
        boolean hasSlip, String slipContentType) {
    static PaymentResponse from(Payment payment, Order order, Instant now) {
        return new PaymentResponse(payment.getId(), order.getId(), payment.getStatus(), order.getStatus(), payment.getAmount(),
                payment.getTransferTime(), payment.getSubmittedAt(), order.getExpiresAt(), now, true, payment.contentType());
    }
}
