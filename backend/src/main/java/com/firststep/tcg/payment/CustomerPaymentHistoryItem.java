package com.firststep.tcg.payment;

import java.math.BigDecimal;
import java.time.Instant;

/** Allowlist for customer history; no storage identifiers or reviewer identity. */
public record CustomerPaymentHistoryItem(Long paymentId, Integer attemptNumber, PaymentStatus status,
        BigDecimal amount, Instant transferTime, Instant submittedAt, Instant reviewedAt,
        String rejectionReason, boolean hasSlip, String slipContentType) { }
