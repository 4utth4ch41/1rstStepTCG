package com.firststep.tcg.payment.verification;

import java.time.Instant;
import java.util.Objects;

/** Immutable audit snapshot. A timeout/stale IN_PROGRESS must not be blindly replayed. */
public record PaymentVerificationAttempt(long paymentId, int attemptNumber, String requestKey,
        String fingerprint, String provider, VerificationStatus status, Instant startedAt,
        Instant finishedAt, String resultCode) {
    public PaymentVerificationAttempt {
        if (paymentId <= 0 || attemptNumber < 1) throw new IllegalArgumentException("Invalid attempt identity");
        requestKey = BankTransactionKey.text(requestKey, 100);
        provider = BankTransactionKey.text(provider, 64);
        if (fingerprint == null || !fingerprint.matches("[a-f0-9]{64}")) throw new IllegalArgumentException("Fingerprint required");
        Objects.requireNonNull(status); Objects.requireNonNull(startedAt);
        startedAt = startedAt.truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        if (finishedAt != null) finishedAt = finishedAt.truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        if (status == VerificationStatus.IN_PROGRESS) {
            if (finishedAt != null || resultCode != null) throw new IllegalArgumentException("Unfinished attempt required");
        } else {
            if (finishedAt == null || finishedAt.isBefore(startedAt)) throw new IllegalArgumentException("Invalid completion time");
            resultCode = BankTransactionKey.text(resultCode, 64);
        }
    }

    public static PaymentVerificationAttempt start(SlipVerificationRequest request, String provider, int number, Instant now) {
        return new PaymentVerificationAttempt(request.paymentId(), number, request.requestKey(), request.fingerprint(provider),
                provider, VerificationStatus.IN_PROGRESS, now, null, null);
    }

    public PaymentVerificationAttempt complete(SlipVerificationResult result, Instant now) {
        if (status != VerificationStatus.IN_PROGRESS) throw new IllegalStateException("Attempt already completed");
        return new PaymentVerificationAttempt(paymentId, attemptNumber, requestKey, fingerprint, provider,
                result.status(), startedAt, now, result.code());
    }

    @Override public String toString() { return "PaymentVerificationAttempt[status=" + status + ", evidence=redacted]"; }
}
