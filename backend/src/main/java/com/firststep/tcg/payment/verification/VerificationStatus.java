package com.firststep.tcg.payment.verification;

/** Technical verification state, never a PaymentStatus or an order approval. */
public enum VerificationStatus {
    IN_PROGRESS, VERIFIED, REJECTED, RETRYABLE_ERROR, UNKNOWN
}
