package com.firststep.tcg.payment.verification.slipok;

import com.firststep.tcg.payment.verification.BankTransactionKey;
import com.firststep.tcg.payment.verification.SlipVerificationRequest;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;

/**
 * Trusted server-side policy, not customer input. Must establish branch/receiver
 * enrollment AND bank transaction identity scope before returning a decision.
 * Masked account/name matching alone is NOT sufficient. There is intentionally
 * no trusting production implementation until these rules have been confirmed.
 */
@FunctionalInterface
public interface SlipOkEvidencePolicy {
    Optional<TrustedIdentity> identify(Evidence evidence, SlipVerificationRequest request);

    record Evidence(String sendingBank, String receivingBank, String transactionReference,
            BigDecimal amount, Instant transferredAt, String receiverAccountType, String receiverAccount,
            String receiverProxyType, String receiverProxy) {
        @Override public String toString() { return "SlipOkEvidence[redacted]"; }
    }
    record TrustedIdentity(BankTransactionKey transaction, String receiverId) {
        public TrustedIdentity {
            if (transaction == null || receiverId == null || receiverId.isBlank()) throw new IllegalArgumentException("Trusted identity required");
        }
        @Override public String toString() { return "TrustedIdentity[redacted]"; }
    }

    static SlipOkEvidencePolicy unverified() { return (evidence, request) -> Optional.empty(); }
}
