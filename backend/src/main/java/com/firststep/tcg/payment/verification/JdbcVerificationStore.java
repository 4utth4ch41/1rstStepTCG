package com.firststep.tcg.payment.verification;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Not a Spring bean or JPA entity: normal startup cannot discover/create these
 * tables via Hibernate update. Enable explicitly only after migration rehearsal.
 *
 * Future orchestrator must lock owner account -> order, then reserve/complete/
 * claim in SHORT transactions. Provider calls belong between those transactions.
 * A unique collision must roll back the WHOLE caller transaction; never catch a
 * PostgreSQL integrity error inside it and continue. Re-read in a new transaction.
 */
public final class JdbcVerificationStore {
    private final JdbcTemplate jdbc;
    public JdbcVerificationStore(JdbcTemplate jdbc) { this.jdbc = Objects.requireNonNull(jdbc); }

    public record Reservation(PaymentVerificationAttempt attempt, boolean created) { }
    public record Claim(BankTransactionKey transaction, long orderId, long paymentId,
            int attemptNumber, Instant claimedAt) {
        @Override public String toString() { return "Claim[evidence=redacted]"; }
    }
    private record Stored(PaymentVerificationAttempt attempt, SlipVerificationResult result) { }

    /** created=false means DO NOT invoke provider again (including stale IN_PROGRESS). */
    public Reservation begin(SlipVerificationRequest request, String provider, int number, Instant now) {
        requireWriteTransaction();
        requireServerOrder(request);
        var found = stored(request, provider);
        if (found.isPresent()) return new Reservation(found.get().attempt(), false);
        var attempt = PaymentVerificationAttempt.start(request, provider, number, now);
        jdbc.update("""
            INSERT INTO payment_verification_attempts
            (payment_id,order_id,attempt_number,request_key,request_fingerprint,provider,
             expected_amount,expected_receiver_id,receiver_config_version,slip_sha256,status,started_at)
            VALUES (?,?,?,?,?,?,?,?,?,?,'IN_PROGRESS',?)
            """, request.paymentId(), request.orderId(), number, request.requestKey(), attempt.fingerprint(), provider,
                request.expectedAmount(), request.expectedReceiverId(), request.receiverConfigVersion(),
                request.slipSha256(), Timestamp.from(attempt.startedAt()));
        return new Reservation(attempt, true);
    }

    /** Final result is append-once; identical completion replay is harmless. */
    public PaymentVerificationAttempt complete(SlipVerificationRequest request, String provider,
            SlipVerificationResult result, Instant now) {
        requireWriteTransaction();
        result = result.checkedAgainst(request);
        var stored = stored(request, provider).orElseThrow(() -> new IllegalStateException("Attempt reservation required"));
        if (stored.attempt().status() != VerificationStatus.IN_PROGRESS) {
            if (!result.equals(stored.result())) throw new IllegalStateException("Attempt result conflict");
            return stored.attempt();
        }
        var completed = stored.attempt().complete(result, now);
        int changed = jdbc.update("""
            UPDATE payment_verification_attempts SET status=?,finished_at=?,result_code=?,
             bank_network=?,bank_reference=?,verified_amount=?,verified_currency=?,verified_receiver_id=?,transferred_at=?
             WHERE payment_id=? AND request_key=? AND status='IN_PROGRESS'
            """, result.status().name(), Timestamp.from(completed.finishedAt()), result.code(),
                result.transaction() == null ? null : result.transaction().network(),
                result.transaction() == null ? null : result.transaction().reference(), result.amount(), result.currency(), result.receiverId(),
                result.transferredAt() == null ? null : Timestamp.from(result.transferredAt()), request.paymentId(), request.requestKey());
        if (changed != 1) throw new IllegalStateException("Concurrent attempt completion; roll back and reconcile");
        return completed;
    }

    /** Claim + future payment finalization must share the caller's transaction. No PAID transition here. */
    public Claim claim(SlipVerificationRequest request, String provider, Instant now) {
        requireWriteTransaction();
        Objects.requireNonNull(now);
        now = now.truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        requireServerOrder(request);
        var stored = stored(request, provider).orElseThrow(() -> new IllegalStateException("Verified attempt required"));
        if (stored.attempt().status() != VerificationStatus.VERIFIED) throw new IllegalStateException("Verified attempt required");
        if (now.isBefore(stored.attempt().finishedAt())) throw new IllegalArgumentException("Claim predates verification");
        var key = stored.result().transaction();
        var existing = findClaim(key);
        if (existing.isPresent()) {
            if (existing.get().orderId() != request.orderId()) throw new BankTransactionClaimConflict();
            return existing.get();
        }
        try {
            jdbc.update("""
            INSERT INTO bank_transaction_claims
            (bank_network,bank_reference,order_id,payment_id,attempt_number,verification_status,claimed_at)
            VALUES (?,?,?,?,?,'VERIFIED',?)
            """, key.network(), key.reference(), request.orderId(), request.paymentId(),
                stored.attempt().attemptNumber(), Timestamp.from(now));
        } catch (org.springframework.dao.DuplicateKeyException ex) {
            // PostgreSQL transaction is aborted: signal conflict and roll back,
            // never continue SQL in this transaction.
            throw new BankTransactionClaimConflict();
        }
        return new Claim(key, request.orderId(), request.paymentId(), stored.attempt().attemptNumber(), now);
    }

    /** Caller must also hold the owner's/order locks and check the latest pending payment. */
    public boolean hasVerifiedClaim(long paymentId, long orderId) {
        return jdbc.queryForObject("""
            SELECT count(*) FROM payment_verification_attempts a JOIN bank_transaction_claims c
            ON c.bank_network=a.bank_network AND c.bank_reference=a.bank_reference AND c.order_id=a.order_id
            WHERE a.payment_id=? AND a.order_id=? AND a.status='VERIFIED'
            """, Long.class, paymentId, orderId) > 0;
    }

    public Optional<Claim> findClaim(BankTransactionKey key) {
        return jdbc.query("SELECT * FROM bank_transaction_claims WHERE bank_network=? AND bank_reference=?",
                (rs, row) -> new Claim(key, rs.getLong("order_id"), rs.getLong("payment_id"),
                        rs.getInt("attempt_number"), rs.getTimestamp("claimed_at").toInstant()),
                key.network(), key.reference()).stream().findFirst();
    }

    private Optional<Stored> stored(SlipVerificationRequest request, String provider) {
        var row = jdbc.query("SELECT * FROM payment_verification_attempts WHERE payment_id=? AND request_key=?",
                (rs, index) -> read(rs), request.paymentId(), request.requestKey()).stream().findFirst();
        if (row.isPresent() && !row.get().attempt().fingerprint().equals(request.fingerprint(provider))) {
            throw new IllegalStateException("Verification request key payload conflict");
        }
        return row;
    }

    private Stored read(ResultSet rs) throws SQLException {
        var status = VerificationStatus.valueOf(rs.getString("status"));
        var finished = rs.getTimestamp("finished_at");
        var attempt = new PaymentVerificationAttempt(rs.getLong("payment_id"), rs.getInt("attempt_number"),
                rs.getString("request_key"), rs.getString("request_fingerprint"), rs.getString("provider"), status,
                rs.getTimestamp("started_at").toInstant(), finished == null ? null : finished.toInstant(), rs.getString("result_code"));
        SlipVerificationResult result = null;
        if (status == VerificationStatus.VERIFIED) {
            result = new SlipVerificationResult(status, attempt.resultCode(),
                    new BankTransactionKey(rs.getString("bank_network"), rs.getString("bank_reference")),
                    rs.getBigDecimal("verified_amount"), rs.getString("verified_currency"), rs.getString("verified_receiver_id"), rs.getTimestamp("transferred_at").toInstant());
        } else if (status != VerificationStatus.IN_PROGRESS) {
            result = SlipVerificationResult.failure(status, attempt.resultCode());
        }
        return new Stored(attempt, result);
    }

    private void requireServerOrder(SlipVerificationRequest request) {
        var amounts = jdbc.query("SELECT o.total_price FROM payments p JOIN orders o ON o.id=p.order_id WHERE p.id=? AND o.id=?",
                (rs, row) -> rs.getBigDecimal(1), request.paymentId(), request.orderId());
        if (amounts.size() != 1 || amounts.getFirst().compareTo(request.expectedAmount()) != 0) {
            throw new IllegalArgumentException("Verification must use the payment's server order total");
        }
    }

    private void requireWriteTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            throw new IllegalStateException("An explicit writable transaction is required");
        }
    }
}
