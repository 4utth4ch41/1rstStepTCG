package com.firststep.tcg.payment.verification;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

/** Never expose this internal evidence as a customer API DTO or log raw provider data. */
public record SlipVerificationResult(VerificationStatus status, String code,
        BankTransactionKey transaction, BigDecimal amount, String currency, String receiverId, Instant transferredAt) {
    public SlipVerificationResult {
        Objects.requireNonNull(status);
        code = BankTransactionKey.text(code, 64); // sanitized adapter code, not provider free text
        if (status == VerificationStatus.IN_PROGRESS) throw new IllegalArgumentException("Final result required");
        if (status == VerificationStatus.VERIFIED) {
            Objects.requireNonNull(transaction);
            amount = SlipVerificationRequest.money(amount);
            if (!"THB".equals(currency)) throw new IllegalArgumentException("Verified THB evidence required");
            receiverId = BankTransactionKey.text(receiverId, 100);
            Objects.requireNonNull(transferredAt);
            transferredAt = transferredAt.truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        } else if (transaction != null || amount != null || currency != null || receiverId != null || transferredAt != null) {
            throw new IllegalArgumentException("Unverified result must not contain trusted bank evidence");
        }
    }

    public static SlipVerificationResult failure(VerificationStatus status, String code) {
        return new SlipVerificationResult(status, code, null, null, null, null, null);
    }

    /** VERIFIED also requires server amount and trusted merchant receiver match. */
    public SlipVerificationResult checkedAgainst(SlipVerificationRequest request) {
        if (status != VerificationStatus.VERIFIED) return this;
        if (amount.compareTo(request.expectedAmount()) != 0) return failure(VerificationStatus.REJECTED, "AMOUNT_MISMATCH");
        if (!receiverId.equals(request.expectedReceiverId())) return failure(VerificationStatus.REJECTED, "RECEIVER_MISMATCH");
        return this;
    }

    @Override public String toString() { return "SlipVerificationResult[status=" + status + ", evidence=redacted]"; }
}
