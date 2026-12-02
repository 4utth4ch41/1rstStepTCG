package com.firststep.tcg.payment.verification;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Durable outbox port. No job is automatically retried after HTTP may have started. */
public interface VerificationJobs {
    enum State { QUEUED, IN_PROGRESS, VERIFIED, REJECTED, UNKNOWN, STALE }
    record Job(long paymentId, String requestKey) { }
    void enqueue(long paymentId, Instant now);
    Optional<Job> start(long paymentId, Instant now);
    void finish(long paymentId, State state, String safeCode, Instant now);
    void staleIfQueued(long paymentId, Instant now);
    Optional<State> state(long paymentId);
    List<Long> pending(int limit);
}
