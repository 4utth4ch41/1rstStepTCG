package com.firststep.tcg.payment.verification;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.*;
import static com.firststep.tcg.payment.verification.VerificationContractTest.*;

/** No Boot context, environment credentials, PostgreSQL driver connection or Flyway. */
class VerificationStoreH2Test {
    JdbcTemplate jdbc;
    TransactionTemplate tx;
    JdbcVerificationStore store;
    @BeforeEach void setup() throws Exception {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:verification-" + UUID.randomUUID()
                + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000", "sa", "");
        try (var connection = ds.getConnection()) {
            assertThat(connection.getMetaData().getURL()).startsWith("jdbc:h2:mem:verification-");
            jdbc = new JdbcTemplate(ds);
            // Minimal synthetic parents; only the NEW script is exercised here.
            jdbc.execute("CREATE TABLE orders(id bigint PRIMARY KEY,total_price numeric(30,2),status varchar(32))");
            jdbc.execute("CREATE TABLE payments(id bigint PRIMARY KEY,order_id bigint NOT NULL REFERENCES orders(id),status varchar(32))");
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/migration/V8__payment_verification_foundation.sql"));
        }
        tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        store = new JdbcVerificationStore(jdbc);
        for (long id = 1; id <= 2; id++) {
            jdbc.update("INSERT INTO orders VALUES(?,198.00,'PAYMENT_REVIEW')", id);
            jdbc.update("INSERT INTO payments VALUES(?,?,'PENDING_REVIEW')", id, id);
        }
    }
    <T> T write(Supplier<T> action) { return tx.execute(status -> action.get()); }
    int rows(String table) { return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class); }
    void verifiedAttempt(SlipVerificationRequest request, String reference) {
        write(() -> store.begin(request, "synthetic-provider", 1, NOW));
        write(() -> store.complete(request, "synthetic-provider", verified(reference), NOW.plusSeconds(1)));
    }

    @Test void sameKeyReplayReturnsExistingReservationWithCreatedFalse() {
        var request = request(1, 1, "request-1");
        var created = write(() -> store.begin(request, "synthetic-provider", 1, NOW));
        var replay = write(() -> store.begin(request, "synthetic-provider", 99, NOW.plusSeconds(10)));
        assertThat(created.created()).isTrue(); assertThat(replay.created()).isFalse();
        assertThat(replay.attempt()).isEqualTo(created.attempt());
        assertThat(rows("payment_verification_attempts")).isEqualTo(1);
        var changed = new SlipVerificationRequest(1, 1, "request-1", new BigDecimal("198"),
                "merchant-receiver-1", "config-2", "image/png", request.slip());
        assertThatThrownBy(() -> write(() -> store.begin(changed, "synthetic-provider", 2, NOW)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("payload conflict");
    }

    @Test void serverOrderTotalAndPaymentOrderBindingAreEnforced() {
        assertThatThrownBy(() -> write(() -> store.begin(request(1, 2, "key"), "provider", 1, NOW)))
                .isInstanceOf(IllegalArgumentException.class);
        var wrongAmount = new SlipVerificationRequest(1, 1, "key", BigDecimal.ONE,
                "merchant-receiver-1", "config-1", "image/png", new byte[]{1});
        assertThatThrownBy(() -> write(() -> store.begin(wrongAmount, "provider", 1, NOW)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(rows("payment_verification_attempts")).isZero();
    }

    @Test void matchingVerifiedEvidenceCanBeClaimedIdempotentlyWithoutPaymentOrOrderTransition() {
        var request = request(1, 1, "key"); verifiedAttempt(request, "bank-ref");
        var claim = write(() -> store.claim(request, "synthetic-provider", NOW.plusSeconds(2)));
        assertThat(write(() -> store.claim(request, "synthetic-provider", NOW.plusSeconds(3)))).isEqualTo(claim);
        assertThat(rows("bank_transaction_claims")).isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT status FROM orders", String.class)).containsOnly("PAYMENT_REVIEW");
        assertThat(jdbc.queryForList("SELECT status FROM payments", String.class)).containsOnly("PENDING_REVIEW");
    }

    @Test void sameTransactionCannotBeUsedByAnotherOrderEvenWithAnotherProvider() {
        var first = request(1, 1, "first"); verifiedAttempt(first, "bank-ref");
        write(() -> store.claim(first, "synthetic-provider", NOW.plusSeconds(2)));
        var second = request(2, 2, "second");
        write(() -> store.begin(second, "another-provider", 1, NOW));
        write(() -> store.complete(second, "another-provider", verified("bank-ref"), NOW.plusSeconds(1)));
        assertThatThrownBy(() -> write(() -> store.claim(second, "another-provider", NOW.plusSeconds(2))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("another order");
        assertThat(rows("bank_transaction_claims")).isEqualTo(1);
    }

    @Test void concurrentCrossOrderClaimsHaveExactlyOneWinner() throws Exception {
        var a = request(1, 1, "a"); var b = request(2, 2, "b");
        verifiedAttempt(a, "same-transaction"); verifiedAttempt(b, "same-transaction");
        try (var pool = Executors.newFixedThreadPool(2)) {
            var gate = new CountDownLatch(1);
            var futures = List.of(a, b).stream().map(request -> pool.submit(() -> {
                gate.await();
                try { write(() -> store.claim(request, "synthetic-provider", NOW.plusSeconds(2))); return true; }
                catch (IllegalStateException | DataIntegrityViolationException conflict) { return false; }
            })).toList();
            gate.countDown();
            int wins = 0; for (var future : futures) if (future.get(15, TimeUnit.SECONDS)) wins++;
            assertThat(wins).isEqualTo(1);
        }
        assertThat(rows("bank_transaction_claims")).isEqualTo(1);
    }

    @Test void unknownRejectedAndInProgressAttemptsCannotClaim() {
        var request = request(1, 1, "key");
        write(() -> store.begin(request, "provider", 1, NOW));
        assertThatThrownBy(() -> write(() -> store.claim(request, "provider", NOW))).isInstanceOf(IllegalStateException.class);
        write(() -> store.complete(request, "provider", SlipVerificationResult.failure(VerificationStatus.UNKNOWN, "TIMEOUT"), NOW));
        assertThatThrownBy(() -> write(() -> store.claim(request, "provider", NOW))).isInstanceOf(IllegalStateException.class);
        var next = request(1, 1, "next");
        write(() -> store.begin(next, "provider", 2, NOW));
        var wrongReceiver = new SlipVerificationResult(VerificationStatus.VERIFIED, "OK", new BankTransactionKey("network", "ref"),
                next.expectedAmount(), "THB", "not-the-merchant", NOW);
        assertThat(write(() -> store.complete(next, "provider", wrongReceiver, NOW)).status()).isEqualTo(VerificationStatus.REJECTED);
        assertThatThrownBy(() -> write(() -> store.claim(next, "provider", NOW))).isInstanceOf(IllegalStateException.class);
        assertThat(rows("bank_transaction_claims")).isZero();
    }

    @Test void completionAndClaimRollBackTogetherAndDoNotApproveOrder() {
        var request = request(1, 1, "key"); write(() -> store.begin(request, "provider", 1, NOW));
        assertThatThrownBy(() -> write(() -> {
            store.complete(request, "provider", verified("ref"), NOW.plusSeconds(1));
            store.claim(request, "provider", NOW.plusSeconds(2));
            throw new IllegalStateException("Synthetic finalize failure");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(rows("bank_transaction_claims")).isZero();
        assertThat(jdbc.queryForObject("SELECT status FROM payment_verification_attempts", String.class)).isEqualTo("IN_PROGRESS");
        write(() -> store.complete(request, "provider", verified("ref"), NOW.plusSeconds(1)));
        assertThat(write(() -> store.claim(request, "provider", NOW.plusSeconds(2))).orderId()).isEqualTo(1);
    }

    @Test void completionReplayPreservesAuditAndContradictoryResultCannotOverwriteIt() {
        var request = request(1, 1, "key"); verifiedAttempt(request, "ref");
        var replay = write(() -> store.complete(request, "synthetic-provider", verified("ref"), NOW.plusSeconds(100)));
        assertThat(replay.finishedAt()).isEqualTo(NOW.plusSeconds(1));
        assertThatThrownBy(() -> write(() -> store.complete(request, "synthetic-provider",
                SlipVerificationResult.failure(VerificationStatus.REJECTED, "INVALID"), NOW.plusSeconds(2))))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test void nanosecondInputsHaveStableIdempotentReplayAtDatabasePrecision() {
        var request = request(1, 1, "precision-key");
        Instant precise = NOW.plusNanos(123456789);
        var first = write(() -> store.begin(request, "provider", 1, precise));
        assertThat(write(() -> store.begin(request, "provider", 1, precise)).attempt()).isEqualTo(first.attempt());
        var result = new SlipVerificationResult(VerificationStatus.VERIFIED, "OK", new BankTransactionKey("network", "ref"),
                request.expectedAmount(), "THB", request.expectedReceiverId(), precise.minusSeconds(1));
        var finished = write(() -> store.complete(request, "provider", result, precise.plusSeconds(1)));
        assertThat(write(() -> store.complete(request, "provider", result, precise.plusSeconds(2)))).isEqualTo(finished);
        var claim = write(() -> store.claim(request, "provider", precise.plusSeconds(2)));
        assertThat(write(() -> store.claim(request, "provider", precise.plusSeconds(3)))).isEqualTo(claim);
    }

    @Test void dbConstraintsRejectForgedClaimsAndMismatchedVerifiedEvidence() {
        var request = request(1, 1, "key"); write(() -> store.begin(request, "provider", 1, NOW));
        assertThatThrownBy(() -> jdbc.update("""
            INSERT INTO bank_transaction_claims VALUES('network','ref',1,1,1,'VERIFIED',CURRENT_TIMESTAMP)
            """)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("""
            UPDATE payment_verification_attempts SET status='VERIFIED',finished_at=CURRENT_TIMESTAMP,
            result_code='OK',bank_network='network',bank_reference='ref',verified_amount=1,
            verified_currency='THB',verified_receiver_id=expected_receiver_id,transferred_at=CURRENT_TIMESTAMP
            """)).isInstanceOf(DataIntegrityViolationException.class);
        verifiedAttempt(request(2, 2, "other"), "other-ref");
        assertThatThrownBy(() -> jdbc.update("""
            INSERT INTO bank_transaction_claims VALUES('synthetic-bank-network','other-ref',1,2,1,'VERIFIED',CURRENT_TIMESTAMP)
            """)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test void writesRequireExplicitTransactionAndNeverUseAutocommitAccidentally() {
        assertThatThrownBy(() -> store.begin(request(1, 1, "key"), "provider", 1, NOW)).isInstanceOf(IllegalStateException.class);
        tx.setReadOnly(true);
        assertThatThrownBy(() -> write(() -> store.begin(request(1, 1, "key"), "provider", 1, NOW)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(rows("payment_verification_attempts")).isZero();
    }
}
