package com.firststep.tcg.payment.verification;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Explicit construction only. No entity, bean, scheduler or startup DB access. */
public final class JdbcVerificationJobs implements VerificationJobs {
    private final JdbcTemplate jdbc;
    public JdbcVerificationJobs(JdbcTemplate jdbc) { this.jdbc = java.util.Objects.requireNonNull(jdbc); }

    /** Future PaymentService hook must enqueue in the SAME transaction as Payment insertion. */
    @Override public void enqueue(long paymentId, Instant now) {
        writeTransaction();
        if (paymentId <= 0) throw new IllegalArgumentException("Positive payment ID required");
        if (state(paymentId).isPresent()) return;
        // Submission's account/order locks serialize callers; the PK is the final guard.
        jdbc.update("INSERT INTO payment_verification_jobs(payment_id,request_key,state,created_at) VALUES(?,?,'QUEUED',?)",
                paymentId, "payment-verification-" + paymentId, timestamp(now));
    }

    @Override public Optional<Job> start(long paymentId, Instant now) {
        writeTransaction();
        int changed = jdbc.update("UPDATE payment_verification_jobs SET state='IN_PROGRESS',started_at=? WHERE payment_id=? AND state='QUEUED'",
                timestamp(now), paymentId);
        if (changed == 0) return Optional.empty();
        return jdbc.query("SELECT request_key FROM payment_verification_jobs WHERE payment_id=?",
                (rs, row) -> new Job(paymentId, rs.getString(1)), paymentId).stream().findFirst();
    }

    @Override public void finish(long paymentId, State state, String safeCode, Instant now) {
        writeTransaction();
        if (state == null || state == State.QUEUED || state == State.IN_PROGRESS) throw new IllegalArgumentException("Final job state required");
        safeCode = BankTransactionKey.text(safeCode, 64);
        if (jdbc.update("UPDATE payment_verification_jobs SET state=?,finished_at=?,result_code=? WHERE payment_id=? AND state='IN_PROGRESS'",
                state.name(), timestamp(now), safeCode, paymentId) != 1) throw new IllegalStateException("Job completion conflict; reconcile without HTTP replay");
    }

    @Override public void staleIfQueued(long paymentId, Instant now) {
        writeTransaction();
        jdbc.update("UPDATE payment_verification_jobs SET state='STALE',started_at=?,finished_at=?,result_code='PAYMENT_NOT_REVIEWABLE' WHERE payment_id=? AND state='QUEUED'",
                timestamp(now), timestamp(now), paymentId);
    }
    @Override public Optional<State> state(long paymentId) {
        return jdbc.query("SELECT state FROM payment_verification_jobs WHERE payment_id=?",
                (rs, row) -> State.valueOf(rs.getString(1)), paymentId).stream().findFirst();
    }
    @Override public List<Long> pending(int limit) {
        if (limit < 1 || limit > 100) throw new IllegalArgumentException("Batch size must be 1-100");
        return jdbc.query("SELECT payment_id FROM payment_verification_jobs WHERE state='QUEUED' ORDER BY created_at,payment_id LIMIT ?",
                (rs, row) -> rs.getLong(1), limit);
    }
    private Timestamp timestamp(Instant now) { return Timestamp.from(now.truncatedTo(ChronoUnit.MICROS)); }
    private void writeTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive() || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            throw new IllegalStateException("Explicit writable transaction required");
        }
    }
}
