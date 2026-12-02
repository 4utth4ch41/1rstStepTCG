package com.firststep.tcg.payment.verification;

import java.time.Duration;
import java.time.Instant;

/** Explicit policy, no automatic scheduler or unbounded retry. UNKNOWN needs reconciliation. */
public record VerificationRetryPolicy(int maxAttempts, Duration backoff, Duration callTimeout) {
    public VerificationRetryPolicy {
        if (maxAttempts < 1 || maxAttempts > 10 || backoff == null || backoff.isZero() || backoff.isNegative()
                || callTimeout == null || callTimeout.isZero() || callTimeout.isNegative()) {
            throw new IllegalArgumentException("Bounded positive retry policy required");
        }
    }

    public boolean mayRetry(PaymentVerificationAttempt attempt, Instant now) {
        return attempt.status() == VerificationStatus.RETRYABLE_ERROR
                && attempt.attemptNumber() < maxAttempts
                && !now.isBefore(attempt.finishedAt().plus(backoff));
    }
}
