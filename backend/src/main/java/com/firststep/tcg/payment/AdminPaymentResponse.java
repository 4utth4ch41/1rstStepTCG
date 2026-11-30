package com.firststep.tcg.payment;

import com.firststep.tcg.order.OrderStatus;
import java.math.BigDecimal;
import java.time.Instant;

/** Admin metadata only: never includes slip key, path, URL or file content. */
public record AdminPaymentResponse(Long paymentId, Long orderId, PaymentStatus status,
        BigDecimal amount, Instant transferTime, Instant submittedAt,
        OrderStatus orderStatus, Instant expiresAt) { }
