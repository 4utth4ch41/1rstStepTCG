package com.firststep.tcg.payment;

import java.time.Clock;
import java.util.Objects;

import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.firststep.tcg.Accounts;
import com.firststep.tcg.order.Order;
import com.firststep.tcg.order.OrderRepository;
import com.firststep.tcg.order.OrderStatus;
import com.firststep.tcg.payment.verification.BankTransactionClaimConflict;
import com.firststep.tcg.payment.verification.JdbcVerificationStore;
import com.firststep.tcg.payment.verification.SlipVerificationProvider;
import com.firststep.tcg.payment.verification.SlipVerificationRequest;
import com.firststep.tcg.payment.verification.SlipVerificationResult;
import com.firststep.tcg.payment.verification.VerificationGateway;
import com.firststep.tcg.payment.verification.VerificationJobs;
import com.firststep.tcg.payment.verification.VerificationRetryPolicy;
import com.firststep.tcg.payment.verification.VerificationStatus;

/**
 * Explicitly constructed core only: no Spring bean/scheduler or live API hook.
 * Migration rehearsal + receiver/identity policy must precede runtime wiring.
 * No automatic PAID, rejection, expiry, stock recovery or HTTP retry here.
 */
public final class PaymentVerificationWorker {

    public enum Outcome {
        NOT_STARTED, VERIFIED, REJECTED, UNKNOWN, STALE
    }

    public record MerchantReceiver(String id, String configVersion) {

        public MerchantReceiver {
            if (id == null || id.isBlank() || configVersion == null || configVersion.isBlank()) {
                throw new IllegalArgumentException("Approved receiver snapshot required");
            }
        }

        @Override
        public String toString() {
            return "MerchantReceiver[redacted]";
        }
    }

    private record Locked(Order order, Payment latest) {

        boolean reviewable(long paymentId) {
            return latest != null && latest.getId().equals(paymentId) && latest.getStatus() == PaymentStatus.PENDING_REVIEW
                    && order.getStatus() == OrderStatus.PAYMENT_REVIEW && order.getStockRestoredAt() == null;
        }
    }
    private final Accounts accounts;
    private final OrderRepository orders;
    private final PaymentRepository payments;
    private final PrivateSlipStorage slips;
    private final JdbcVerificationStore evidence;
    private final VerificationJobs jobs;
    private final VerificationGateway gateway;
    private final String providerId;
    private final MerchantReceiver receiver;
    private final Clock clock;
    private final TransactionTemplate transactions;

    public PaymentVerificationWorker(Accounts accounts, OrderRepository orders, PaymentRepository payments,
            PrivateSlipStorage slips, JdbcVerificationStore evidence, VerificationJobs jobs,
            SlipVerificationProvider provider, VerificationRetryPolicy policy, MerchantReceiver receiver,
            Clock clock, PlatformTransactionManager transactionManager) {
        this.accounts = Objects.requireNonNull(accounts);
        this.orders = Objects.requireNonNull(orders);
        this.payments = Objects.requireNonNull(payments);
        this.slips = Objects.requireNonNull(slips);
        this.evidence = Objects.requireNonNull(evidence);
        this.jobs = Objects.requireNonNull(jobs);
        this.gateway = new VerificationGateway(provider, policy);
        this.providerId = provider.id();
        this.receiver = Objects.requireNonNull(receiver);
        this.clock = Objects.requireNonNull(clock);
        this.transactions = new TransactionTemplate(transactionManager);
        this.transactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.transactions.setTimeout(10);
    }

    public Outcome process(long paymentId) {
        // Suspending a caller transaction would still leave its locks held during HTTP.
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Worker must start outside any database transaction");
        }
        if (paymentId <= 0) {
            throw new IllegalArgumentException("Positive payment ID required");
        }
        SlipVerificationRequest request = transactions.execute(status -> prepare(paymentId));
        if (request == null) {
            return Outcome.NOT_STARTED;
        }
        // Both preparation's connection and ALL account/order locks have been released.
        var result = gateway.verify(request);
        try {
            return transactions.execute(status -> finish(request, result, false));
        } catch (BankTransactionClaimConflict conflict) {
            // A PostgreSQL unique conflict aborts that transaction. Record the
            // business conflict only AFTER rollback, in a fresh transaction.
            return transactions.execute(status -> finish(request, result, true));
        }
    }

    private SlipVerificationRequest prepare(long paymentId) {
        var locked = lock(paymentId);
        if (locked == null || !locked.reviewable(paymentId)) {
            jobs.staleIfQueued(paymentId, clock.instant());
            return null;
        }
        var reserved = jobs.start(paymentId, clock.instant());
        if (reserved.isEmpty()) {
            return null; // Already in-flight/completed/unknown: NEVER resend.

        }
        var payment = locked.latest();
        var request = new SlipVerificationRequest(paymentId, locked.order().getId(), reserved.get().requestKey(),
                locked.order().getTotalPrice(), receiver.id(), receiver.configVersion(), payment.contentType(), slips.read(payment.slipKey()));
        var attempt = evidence.begin(request, providerId, 1, clock.instant());
        if (!attempt.created()) {
            jobs.finish(paymentId, VerificationJobs.State.UNKNOWN, "EXISTING_ATTEMPT_RECONCILE", clock.instant());
            return null;
        }
        return request;
    }

    private Outcome finish(SlipVerificationRequest request, SlipVerificationResult result, boolean claimConflict) {
        var locked = lock(request.paymentId());
        if (locked == null) {
            throw new IllegalStateException("Payment disappeared; reconcile without HTTP replay");
        }
        evidence.complete(request, providerId, result, clock.instant());
        if (!locked.reviewable(request.paymentId())) {
            jobs.finish(request.paymentId(), VerificationJobs.State.STALE, "PAYMENT_CHANGED_DURING_VERIFICATION", clock.instant());
            return Outcome.STALE;
        }
        if (claimConflict) {
            jobs.finish(request.paymentId(), VerificationJobs.State.REJECTED, "BANK_TRANSACTION_ALREADY_USED", clock.instant());
            return Outcome.REJECTED;
        }
        if (result.status() == VerificationStatus.VERIFIED) {
            evidence.claim(request, providerId, clock.instant());
            jobs.finish(request.paymentId(), VerificationJobs.State.VERIFIED, result.code(), clock.instant());
            return Outcome.VERIFIED;
        }
        var state = result.status() == VerificationStatus.REJECTED ? VerificationJobs.State.REJECTED : VerificationJobs.State.UNKNOWN;
        jobs.finish(request.paymentId(), state, result.code(), clock.instant());
        return state == VerificationJobs.State.REJECTED ? Outcome.REJECTED : Outcome.UNKNOWN;
    }

    private Locked lock(long paymentId) {
        var orderId = payments.findOrderIdByPaymentId(paymentId);
        if (orderId.isEmpty()) {
            return null;
        }
        var ownerId = orders.findOwnerId(orderId.get());
        if (ownerId.isEmpty()) {
            return null;
        }
        accounts.findForOrderUpdate(ownerId.get()).orElseThrow(() -> new IllegalStateException("Order owner missing"));
        var order = orders.findForUpdate(orderId.get()).orElseThrow(() -> new IllegalStateException("Order missing"));
        return new Locked(order, payments.findTopByOrderIdOrderByAttemptNumberDesc(orderId.get()).orElse(null));
    }
}
