package com.firststep.tcg.payment.verification;

import java.util.Objects;
import java.util.concurrent.TimeoutException;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Explicitly constructed foundation, not an auto-wired production service. */
public final class VerificationGateway {
    private final SlipVerificationProvider provider;
    private final VerificationRetryPolicy policy;

    public VerificationGateway(SlipVerificationProvider provider, VerificationRetryPolicy policy) {
        this.provider = Objects.requireNonNull(provider); this.policy = Objects.requireNonNull(policy);
    }

    /** Caller must persist an IN_PROGRESS reservation before invoking, and finalize afterwards. */
    public SlipVerificationResult verify(SlipVerificationRequest request) {
        Objects.requireNonNull(request);
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("External verification must run outside database transactions");
        }
        try {
            return Objects.requireNonNull(provider.verify(request, policy.callTimeout())).checkedAgainst(request);
        } catch (TimeoutException ex) {
            // Provider might have processed/charged the request: never silently retry.
            return SlipVerificationResult.failure(VerificationStatus.UNKNOWN, "PROVIDER_TIMEOUT");
        } catch (RuntimeException ex) {
            // Do not persist exception text: adapters/HTTP clients may include secrets.
            return SlipVerificationResult.failure(VerificationStatus.UNKNOWN, "PROVIDER_ERROR");
        }
    }
}
