package com.firststep.tcg.payment.verification;

import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

/**
 * Future AdminReview hook, deliberately NOT wired until V8/V9 are rehearsed.
 */
public final class PaymentVerificationApprovalGuard {

    private final VerificationJobs jobs;
    private final JdbcVerificationStore evidence;

    public PaymentVerificationApprovalGuard(VerificationJobs jobs, JdbcVerificationStore evidence) {
        this.jobs = java.util.Objects.requireNonNull(jobs);
        this.evidence = java.util.Objects.requireNonNull(evidence);
    }

    /**
     * Invoke AFTER existing latest-attempt validation under owner -> order
     * locks.
     */
    public void requireVerifiedClaim(long paymentId, long orderId) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            throw new IllegalStateException("Approval guard requires the order review transaction");
        }
        if (jobs.state(paymentId).orElse(null) != VerificationJobs.State.VERIFIED
                || !evidence.hasVerifiedClaim(paymentId, orderId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "ยังไม่มีผลตรวจและธุรกรรมที่ยืนยันสำหรับคำสั่งซื้อนี้");
        }
    }
}
