package com.firststep.tcg.payment.verification;

import java.time.Duration;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static com.firststep.tcg.payment.verification.VerificationContractTest.*;

class VerificationGatewayTest {
    final SlipVerificationProvider provider = mock(SlipVerificationProvider.class);
    final Duration timeout = Duration.ofSeconds(5);
    final VerificationGateway gateway = new VerificationGateway(provider,
            new VerificationRetryPolicy(3, Duration.ofSeconds(30), timeout));
    @AfterEach void clear() { TransactionSynchronizationManager.clear(); }

    @Test void mockVerifiedResultNeedsExpectedValuesAndDoesNotApproveAnyPayment() throws Exception {
        var request = request(1, 1, "key");
        when(provider.verify(request, timeout)).thenReturn(verified("ref"));
        assertThat(gateway.verify(request).status()).isEqualTo(VerificationStatus.VERIFIED);
        verify(provider, times(1)).verify(request, timeout);
    }

    @Test void timeoutIsUnknownAndDoesNotTriggerAnotherCall() throws Exception {
        var request = request(1, 1, "key");
        when(provider.verify(request, timeout)).thenThrow(new TimeoutException("secret in transport"));
        var result = gateway.verify(request);
        assertThat(result.status()).isEqualTo(VerificationStatus.UNKNOWN);
        assertThat(result.code()).isEqualTo("PROVIDER_TIMEOUT");
        assertThat(result.toString()).doesNotContain("secret");
        verify(provider, times(1)).verify(request, timeout);
    }

    @Test void providerExceptionAndNullAreNotSuccessfulAndDoNotLeakTransportText() throws Exception {
        var request = request(1, 1, "key");
        when(provider.verify(request, timeout)).thenThrow(new IllegalStateException("credential-secret"));
        assertThat(gateway.verify(request)).isEqualTo(SlipVerificationResult.failure(VerificationStatus.UNKNOWN, "PROVIDER_ERROR"));
        doReturn(null).when(provider).verify(request, timeout);
        assertThat(gateway.verify(request).status()).isEqualTo(VerificationStatus.UNKNOWN);
    }

    @Test void realTransactionPreventsAnyProviderInvocation() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        assertThatThrownBy(() -> gateway.verify(request(1, 1, "key"))).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(provider);
    }

    @Test void explicitProviderRetryableResultRemainsAnErrorWithoutAutomaticRetry() throws Exception {
        var request = request(1, 1, "key");
        when(provider.verify(request, timeout)).thenReturn(SlipVerificationResult.failure(VerificationStatus.RETRYABLE_ERROR, "BANK_DELAY"));
        assertThat(gateway.verify(request).status()).isEqualTo(VerificationStatus.RETRYABLE_ERROR);
        verify(provider, times(1)).verify(request, timeout);
    }
}
