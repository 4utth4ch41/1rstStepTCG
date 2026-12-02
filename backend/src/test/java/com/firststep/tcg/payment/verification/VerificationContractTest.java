package com.firststep.tcg.payment.verification;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class VerificationContractTest {
    static final Instant NOW = Instant.parse("2026-12-02T00:00:00Z");
    static SlipVerificationRequest request(long payment, long order, String key) {
        return new SlipVerificationRequest(payment, order, key, new BigDecimal("198.00"),
                "merchant-receiver-1", "config-1", "image/png", new byte[]{1, 2, 3});
    }
    static SlipVerificationResult verified(String reference) {
        return new SlipVerificationResult(VerificationStatus.VERIFIED, "VERIFIED",
                new BankTransactionKey("synthetic-bank-network", reference), new BigDecimal("198.00"),
                "THB", "merchant-receiver-1", NOW.minusSeconds(1));
    }

    @Test void requestDefensivelyCopiesEvidenceAndRedactsLogs() {
        byte[] bytes = {1, 2, 3};
        var request = new SlipVerificationRequest(1, 1, "request-1", BigDecimal.TEN,
                "private-receiver", "config-1", "image/png", bytes);
        String hash = request.slipSha256();
        bytes[0] = 9; request.slip()[0] = 8;
        assertThat(request.slipSha256()).isEqualTo(hash);
        assertThat(request.toString()).doesNotContain("private-receiver", "request-1", hash);
        assertThat(verified("bank-private-reference").toString()).doesNotContain("bank-private-reference");
        assertThat(new BankTransactionKey("network", "private-ref").toString()).doesNotContain("private-ref");
    }

    @Test void invalidInputsCannotBecomeRequestsOrVerifiedResults() {
        assertThatThrownBy(() -> request(0, 1, "request-1")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> request(1, 1, " key ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BankTransactionKey("network", "\nref")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SlipVerificationRequest.money(new BigDecimal("1.001"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SlipVerificationRequest.money(new BigDecimal("-1"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SlipVerificationRequest(1, 1, "key", BigDecimal.TEN, "receiver", "v1", "text/html", new byte[]{1}))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SlipVerificationRequest(1, 1, "key", BigDecimal.TEN, "receiver", "v1", "image/png", new byte[0]))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SlipVerificationRequest(1, 1, "key", BigDecimal.TEN, "receiver", "v1", "image/png", new byte[5 * 1024 * 1024 + 1]))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SlipVerificationResult(VerificationStatus.VERIFIED, "OK",
                new BankTransactionKey("network", "ref"), BigDecimal.TEN, "USD", "receiver", NOW))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SlipVerificationResult.failure(VerificationStatus.VERIFIED, "OK"))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> SlipVerificationResult.failure(VerificationStatus.IN_PROGRESS, "OK"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void fingerprintBindsProviderServerOrderReceiverConfigAndSlip() {
        var original = request(1, 1, "key");
        assertThat(original.fingerprint("provider-a")).isEqualTo(request(1, 1, "other-key").fingerprint("provider-a"));
        assertThat(original.fingerprint("provider-a")).isNotEqualTo(original.fingerprint("provider-b"));
        assertThat(original.fingerprint("provider-a")).isNotEqualTo(request(2, 1, "key").fingerprint("provider-a"));
        for (var changed : new SlipVerificationRequest[]{
                new SlipVerificationRequest(1, 1, "key", BigDecimal.ONE, "merchant-receiver-1", "config-1", "image/png", original.slip()),
                new SlipVerificationRequest(1, 1, "key", original.expectedAmount(), "receiver-2", "config-1", "image/png", original.slip()),
                new SlipVerificationRequest(1, 1, "key", original.expectedAmount(), "merchant-receiver-1", "config-2", "image/png", original.slip()),
                new SlipVerificationRequest(1, 1, "key", original.expectedAmount(), "merchant-receiver-1", "config-1", "image/png", new byte[]{9})}) {
            assertThat(changed.fingerprint("provider-a")).isNotEqualTo(original.fingerprint("provider-a"));
        }
    }

    @Test void amountAndReceiverMustMatchEvenWhenProviderSaysVerified() {
        var request = request(1, 1, "key");
        assertThat(verified("ref").checkedAgainst(request).status()).isEqualTo(VerificationStatus.VERIFIED);
        var wrongAmount = new SlipVerificationResult(VerificationStatus.VERIFIED, "OK", new BankTransactionKey("network", "ref"),
                BigDecimal.ONE, "THB", request.expectedReceiverId(), NOW);
        assertThat(wrongAmount.checkedAgainst(request).code()).isEqualTo("AMOUNT_MISMATCH");
        var wrongReceiver = new SlipVerificationResult(VerificationStatus.VERIFIED, "OK", new BankTransactionKey("network", "ref"),
                request.expectedAmount(), "THB", "other-receiver", NOW);
        assertThat(wrongReceiver.checkedAgainst(request).code()).isEqualTo("RECEIVER_MISMATCH");
    }

    @Test void attemptIsCompleteOnceAndTimeCannotGoBackwards() {
        var started = PaymentVerificationAttempt.start(request(1, 1, "key"), "synthetic-provider", 1, NOW);
        assertThat(started.status()).isEqualTo(VerificationStatus.IN_PROGRESS);
        assertThatThrownBy(() -> started.complete(verified("ref"), NOW.minusSeconds(1))).isInstanceOf(IllegalArgumentException.class);
        var done = started.complete(verified("ref"), NOW.plusSeconds(1));
        assertThat(done.status()).isEqualTo(VerificationStatus.VERIFIED);
        assertThatThrownBy(() -> done.complete(verified("ref"), NOW.plusSeconds(2))).isInstanceOf(IllegalStateException.class);
    }

    @Test void retryIsBoundedAndNeverAutomaticallyRetriesUnknownOrVerified() {
        var policy = new VerificationRetryPolicy(2, Duration.ofSeconds(30), Duration.ofSeconds(5));
        var started = PaymentVerificationAttempt.start(request(1, 1, "key"), "synthetic-provider", 1, NOW);
        var retryable = started.complete(SlipVerificationResult.failure(VerificationStatus.RETRYABLE_ERROR, "BANK_DELAY"), NOW);
        assertThat(policy.mayRetry(retryable, NOW.plusSeconds(29))).isFalse();
        assertThat(policy.mayRetry(retryable, NOW.plusSeconds(30))).isTrue();
        var capped = PaymentVerificationAttempt.start(request(1, 1, "key-2"), "synthetic-provider", 2, NOW)
                .complete(SlipVerificationResult.failure(VerificationStatus.RETRYABLE_ERROR, "BANK_DELAY"), NOW);
        assertThat(policy.mayRetry(capped, NOW.plusSeconds(60))).isFalse();
        for (var status : new VerificationStatus[]{VerificationStatus.UNKNOWN, VerificationStatus.REJECTED}) {
            assertThat(policy.mayRetry(started.complete(SlipVerificationResult.failure(status, "NO_RETRY"), NOW), NOW.plusSeconds(60))).isFalse();
        }
        assertThat(policy.mayRetry(started, NOW.plusSeconds(60))).isFalse();
        assertThat(policy.mayRetry(started.complete(verified("ref"), NOW), NOW.plusSeconds(60))).isFalse();
        assertThatThrownBy(() -> new VerificationRetryPolicy(0, Duration.ofSeconds(1), Duration.ofSeconds(1))).isInstanceOf(IllegalArgumentException.class);
    }
}
