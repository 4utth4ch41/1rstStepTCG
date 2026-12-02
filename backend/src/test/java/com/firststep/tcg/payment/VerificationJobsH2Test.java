package com.firststep.tcg.payment;

import com.firststep.tcg.payment.verification.VerificationJobs.State;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class VerificationJobsH2Test {
    static final Instant NOW = Instant.parse("2026-12-02T00:00:00Z");
    VerificationJobFixture fixture;
    @BeforeEach void setup() throws Exception { fixture = new VerificationJobFixture(); }

    @Test void enqueueSharesSubmissionTransactionAndRollbackLeavesNoOrphanJob() {
        assertThatThrownBy(() -> fixture.change(() -> {
            fixture.jdbc.update("INSERT INTO payments VALUES(3)");
            fixture.jobs.enqueue(3, NOW);
            throw new IllegalStateException("synthetic rollback");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(fixture.jobs.state(3)).isEmpty();
        assertThat(fixture.jdbc.queryForObject("SELECT count(*) FROM payments WHERE id=3", Integer.class)).isZero();
    }

    @Test void enqueueReplayNeverResetsAnExistingOrCompletedJob() {
        fixture.change(() -> fixture.jobs.enqueue(1, NOW));
        fixture.change(() -> fixture.jobs.enqueue(1, NOW.plusSeconds(1)));
        assertThat(fixture.jobs.pending(10)).containsExactly(1L);
        var first = fixture.write(() -> fixture.jobs.start(1, NOW.plusSeconds(2))).orElseThrow();
        assertThat(first.requestKey()).isEqualTo("payment-verification-1");
        fixture.change(() -> fixture.jobs.finish(1, State.UNKNOWN, "TIMEOUT", NOW.plusSeconds(3)));
        fixture.change(() -> fixture.jobs.enqueue(1, NOW.plusSeconds(4)));
        assertThat(fixture.write(() -> fixture.jobs.start(1, NOW.plusSeconds(5)))).isEmpty();
        assertThat(fixture.jobs.pending(10)).isEmpty();
        assertThat(fixture.jobs.state(1)).contains(State.UNKNOWN);
    }

    @Test void concurrentConsumersStartExactlyOnce() throws Exception {
        fixture.change(() -> fixture.jobs.enqueue(1, NOW));
        try (var pool = Executors.newFixedThreadPool(2)) {
            var gate = new CountDownLatch(1);
            var a = pool.submit(() -> { gate.await(); return fixture.write(() -> fixture.jobs.start(1, NOW)).isPresent(); });
            var b = pool.submit(() -> { gate.await(); return fixture.write(() -> fixture.jobs.start(1, NOW)).isPresent(); });
            gate.countDown();
            assertThat(java.util.List.of(a.get(10, TimeUnit.SECONDS), b.get(10, TimeUnit.SECONDS))).containsExactlyInAnyOrder(true, false);
        }
    }

    @Test void rollbackOfFinalizationKeepsInFlightJobForReconciliation() {
        fixture.change(() -> fixture.jobs.enqueue(1, NOW));
        fixture.write(() -> fixture.jobs.start(1, NOW));
        assertThatThrownBy(() -> fixture.change(() -> {
            fixture.jobs.finish(1, State.VERIFIED, "OK", NOW.plusSeconds(1));
            throw new IllegalStateException("synthetic commit failure");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(fixture.jobs.state(1)).contains(State.IN_PROGRESS);
        assertThat(fixture.jobs.pending(100)).isEmpty();
    }

    @Test void staleMarkCannotOverwriteInFlightOrCompletedWork() {
        fixture.change(() -> fixture.jobs.enqueue(1, NOW));
        fixture.change(() -> fixture.jobs.staleIfQueued(1, NOW));
        assertThat(fixture.jobs.state(1)).contains(State.STALE);
        fixture.change(() -> fixture.jobs.enqueue(2, NOW));
        fixture.write(() -> fixture.jobs.start(2, NOW));
        fixture.change(() -> fixture.jobs.staleIfQueued(2, NOW));
        assertThat(fixture.jobs.state(2)).contains(State.IN_PROGRESS);
    }

    @Test void invalidTransitionsAndInvalidBatchSizeAreRejected() {
        fixture.change(() -> fixture.jobs.enqueue(1, NOW));
        assertThatThrownBy(() -> fixture.change(() -> fixture.jobs.finish(1, State.VERIFIED, "OK", NOW)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> fixture.jobs.pending(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> fixture.jobs.pending(101)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> fixture.jdbc.update("UPDATE payment_verification_jobs SET state='VERIFIED' WHERE payment_id=1"))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    @Test void explicitWriteTransactionIsRequired() {
        assertThatThrownBy(() -> fixture.jobs.enqueue(1, NOW)).isInstanceOf(IllegalStateException.class);
        fixture.transactions.setReadOnly(true);
        assertThatThrownBy(() -> fixture.change(() -> fixture.jobs.enqueue(1, NOW))).isInstanceOf(IllegalStateException.class);
        assertThat(fixture.jobs.pending(10)).isEmpty();
    }
}
