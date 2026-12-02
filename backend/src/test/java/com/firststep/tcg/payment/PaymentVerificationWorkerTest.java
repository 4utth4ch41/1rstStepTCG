package com.firststep.tcg.payment;

import com.firststep.tcg.Account;
import com.firststep.tcg.Accounts;
import com.firststep.tcg.order.Order;
import com.firststep.tcg.order.OrderRepository;
import com.firststep.tcg.order.OrderStatus;
import com.firststep.tcg.payment.verification.*;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PaymentVerificationWorkerTest {
    static final Instant NOW = Instant.parse("2026-12-02T00:00:00Z");
    final Accounts accounts = mock(Accounts.class);
    final OrderRepository orders = mock(OrderRepository.class);
    final PaymentRepository payments = mock(PaymentRepository.class);
    final Order order = mock(Order.class);
    final Payment payment = mock(Payment.class);
    final PrivateSlipStorage slips = mock(PrivateSlipStorage.class);
    final JdbcVerificationStore evidence = mock(JdbcVerificationStore.class);
    final SlipVerificationProvider provider = mock(SlipVerificationProvider.class);
    VerificationJobFixture fixture;
    PaymentVerificationWorker worker;

    @BeforeEach void setup() throws Exception {
        fixture = new VerificationJobFixture();
        fixture.change(() -> fixture.jobs.enqueue(1, NOW));
        when(payments.findOrderIdByPaymentId(1L)).thenReturn(Optional.of(100L));
        when(orders.findOwnerId(100L)).thenReturn(Optional.of(7L));
        when(accounts.findForOrderUpdate(7L)).thenReturn(Optional.of(mock(Account.class)));
        when(orders.findForUpdate(100L)).thenReturn(Optional.of(order));
        when(payments.findTopByOrderIdOrderByAttemptNumberDesc(100L)).thenReturn(Optional.of(payment));
        when(order.getId()).thenReturn(100L); when(order.getStatus()).thenReturn(OrderStatus.PAYMENT_REVIEW);
        when(order.getTotalPrice()).thenReturn(new BigDecimal("198.00"));
        when(payment.getId()).thenReturn(1L); when(payment.getStatus()).thenReturn(PaymentStatus.PENDING_REVIEW);
        when(payment.contentType()).thenReturn("image/png"); when(payment.slipKey()).thenReturn("slip-synthetic.png");
        when(slips.read("slip-synthetic.png")).thenReturn(new byte[]{1, 2, 3});
        when(provider.id()).thenReturn("synthetic-provider");
        when(provider.verify(any(), any())).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            SlipVerificationRequest request = invocation.getArgument(0);
            assertThat(request.expectedAmount()).isEqualByComparingTo("198.00");
            return verified();
        });
        when(evidence.begin(any(), eq("synthetic-provider"), eq(1), any())).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            SlipVerificationRequest request = invocation.getArgument(0);
            return new JdbcVerificationStore.Reservation(PaymentVerificationAttempt.start(request, "synthetic-provider", 1, NOW), true);
        });
        when(evidence.complete(any(), eq("synthetic-provider"), any(), any())).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            return PaymentVerificationAttempt.start(invocation.getArgument(0), "synthetic-provider", 1, NOW)
                    .complete(invocation.getArgument(2), NOW);
        });
        worker = new PaymentVerificationWorker(accounts, orders, payments, slips, evidence, fixture.jobs, provider,
                new VerificationRetryPolicy(1, Duration.ofSeconds(30), Duration.ofSeconds(3)),
                new PaymentVerificationWorker.MerchantReceiver("synthetic-merchant", "fixture-version"),
                Clock.fixed(NOW, ZoneOffset.UTC), fixture.manager);
        clearInvocations(provider);
    }
    SlipVerificationResult verified() {
        return new SlipVerificationResult(VerificationStatus.VERIFIED, "OK", new BankTransactionKey("synthetic", "fixture-ref"),
                new BigDecimal("198.00"), "THB", "synthetic-merchant", NOW.minusSeconds(1));
    }

    @Test void twoShortTransactionsSurroundProviderAndNeverApprovePayment() throws Exception {
        assertThat(worker.process(1)).isEqualTo(PaymentVerificationWorker.Outcome.VERIFIED);
        assertThat(fixture.jobs.state(1)).contains(VerificationJobs.State.VERIFIED);
        verify(evidence).claim(any(), eq("synthetic-provider"), eq(NOW));
        verify(provider, times(1)).verify(any(), any());
        verify(order, never()).approvePayment(); verify(order, never()).rejectPayment();
        verify(payment, never()).approve(any(), any()); verify(payment, never()).reject(any(), any(), any());
        verify(order, never()).getItems();
        var sequence = inOrder(payments, orders, accounts);
        for (int phase = 0; phase < 2; phase++) {
            sequence.verify(payments).findOrderIdByPaymentId(1L);
            sequence.verify(orders).findOwnerId(100L);
            sequence.verify(accounts).findForOrderUpdate(7L);
            sequence.verify(orders).findForUpdate(100L);
            sequence.verify(payments).findTopByOrderIdOrderByAttemptNumberDesc(100L);
        }
    }

    @Test void timeoutAndDuplicateWorkerDeliveryDoNotSendHttpAgain() throws Exception {
        doThrow(new TimeoutException()).when(provider).verify(any(), any());
        assertThat(worker.process(1)).isEqualTo(PaymentVerificationWorker.Outcome.UNKNOWN);
        assertThat(worker.process(1)).isEqualTo(PaymentVerificationWorker.Outcome.NOT_STARTED);
        assertThat(fixture.jobs.state(1)).contains(VerificationJobs.State.UNKNOWN);
        assertThat(fixture.jobs.pending(100)).isEmpty(); verify(provider, times(1)).verify(any(), any());
        verify(evidence, never()).claim(any(), any(), any());
    }

    @Test void providerRejectionRemainsForAdminDecision() throws Exception {
        doReturn(SlipVerificationResult.failure(VerificationStatus.REJECTED, "AMOUNT_MISMATCH")).when(provider).verify(any(), any());
        assertThat(worker.process(1)).isEqualTo(PaymentVerificationWorker.Outcome.REJECTED);
        verify(order, never()).rejectPayment(); verify(payment, never()).reject(any(), any(), any());
        verify(evidence, never()).claim(any(), any(), any());
    }

    @Test void retryableProviderErrorIsHeldWithoutAutomaticRetry() throws Exception {
        doReturn(SlipVerificationResult.failure(VerificationStatus.RETRYABLE_ERROR, "BANK_DELAY")).when(provider).verify(any(), any());
        assertThat(worker.process(1)).isEqualTo(PaymentVerificationWorker.Outcome.UNKNOWN);
        assertThat(worker.process(1)).isEqualTo(PaymentVerificationWorker.Outcome.NOT_STARTED);
        verify(provider, times(1)).verify(any(), any());
    }

    @Test void reviewedPaymentBeforePreparationSkipsProvider() throws Exception {
        when(payment.getStatus()).thenReturn(PaymentStatus.APPROVED);
        assertThat(worker.process(1)).isEqualTo(PaymentVerificationWorker.Outcome.NOT_STARTED);
        assertThat(fixture.jobs.state(1)).contains(VerificationJobs.State.STALE);
        verify(provider, never()).verify(any(), any()); verifyNoInteractions(slips, evidence);
    }

    @Test void orderChangedDuringHttpIsRecheckedAndCannotClaimOrApprove() throws Exception {
        doAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            when(order.getStatus()).thenReturn(OrderStatus.PAID);
            return verified();
        }).when(provider).verify(any(), any());
        assertThat(worker.process(1)).isEqualTo(PaymentVerificationWorker.Outcome.STALE);
        assertThat(fixture.jobs.state(1)).contains(VerificationJobs.State.STALE);
        verify(evidence, never()).claim(any(), any(), any());
    }

    @Test void duplicateBankClaimIsRecordedOnlyAfterFailedTransactionRollsBack() {
        when(evidence.claim(any(), any(), any())).thenThrow(new BankTransactionClaimConflict());
        assertThat(worker.process(1)).isEqualTo(PaymentVerificationWorker.Outcome.REJECTED);
        assertThat(fixture.jobs.state(1)).contains(VerificationJobs.State.REJECTED);
        assertThat(fixture.jdbc.queryForObject("SELECT result_code FROM payment_verification_jobs", String.class))
                .isEqualTo("BANK_TRANSACTION_ALREADY_USED");
        verify(evidence, times(2)).complete(any(), any(), any(), any());
        verify(evidence, times(1)).claim(any(), any(), any());
    }

    @Test void finalizeFailureLeavesInProgressAndRetryDoesNotInvokeProvider() throws Exception {
        when(evidence.complete(any(), any(), any(), any())).thenThrow(new IllegalStateException("synthetic DB failure"));
        assertThatThrownBy(() -> worker.process(1)).isInstanceOf(IllegalStateException.class);
        assertThat(fixture.jobs.state(1)).contains(VerificationJobs.State.IN_PROGRESS);
        assertThat(worker.process(1)).isEqualTo(PaymentVerificationWorker.Outcome.NOT_STARTED);
        verify(provider, times(1)).verify(any(), any());
    }

    @Test void concurrentDeliveryCannotStartSecondProviderRequest() throws Exception {
        var entered = new CountDownLatch(1); var release = new CountDownLatch(1);
        doAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            entered.countDown(); if (!release.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Fixture timeout");
            return verified();
        }).when(provider).verify(any(), any());
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> worker.process(1));
            try {
                assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
                assertThat(pool.submit(() -> worker.process(1)).get(5, TimeUnit.SECONDS)).isEqualTo(PaymentVerificationWorker.Outcome.NOT_STARTED);
            } finally { release.countDown(); }
            assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo(PaymentVerificationWorker.Outcome.VERIFIED);
        }
        verify(provider, times(1)).verify(any(), any());
    }

    @Test void callerTransactionIsRejectedInsteadOfSuspendedAcrossHttp() throws Exception {
        assertThatThrownBy(() -> fixture.change(() -> worker.process(1))).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(accounts, orders, payments);
        verify(provider, never()).verify(any(), any());
        assertThat(fixture.jobs.state(1)).contains(VerificationJobs.State.QUEUED);
    }

    @Test void failureBeforeHttpRollsBackReservationAndDoesNotReadProvider() throws Exception {
        when(slips.read(anyString())).thenThrow(new IllegalStateException("synthetic missing file"));
        assertThatThrownBy(() -> worker.process(1)).isInstanceOf(IllegalStateException.class);
        assertThat(fixture.jobs.state(1)).contains(VerificationJobs.State.QUEUED);
        verify(provider, never()).verify(any(), any());
    }

    @Test void existingAuditAttemptIsNotResentEvenIfOutboxWasRecreated() throws Exception {
        when(evidence.begin(any(), any(), anyInt(), any())).thenAnswer(invocation -> new JdbcVerificationStore.Reservation(
                PaymentVerificationAttempt.start(invocation.getArgument(0), "synthetic-provider", 1, NOW), false));
        assertThat(worker.process(1)).isEqualTo(PaymentVerificationWorker.Outcome.NOT_STARTED);
        assertThat(fixture.jobs.state(1)).contains(VerificationJobs.State.UNKNOWN);
        verify(provider, never()).verify(any(), any());
    }
}
