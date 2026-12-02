package com.firststep.tcg.payment;

import com.firststep.tcg.payment.verification.*;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class PaymentVerificationApprovalGuardTest {
    VerificationJobFixture fixture;
    final JdbcVerificationStore evidence = mock(JdbcVerificationStore.class);
    PaymentVerificationApprovalGuard guard;
    final Instant now = Instant.parse("2026-12-02T00:00:00Z");
    @BeforeEach void setup() throws Exception {
        fixture = new VerificationJobFixture();
        fixture.change(() -> fixture.jobs.enqueue(1, now));
        guard = new PaymentVerificationApprovalGuard(fixture.jobs, evidence);
    }
    @Test void bothVerifiedJobAndCorrectOrderClaimAreRequired() {
        fixture.write(() -> fixture.jobs.start(1, now));
        fixture.change(() -> fixture.jobs.finish(1, VerificationJobs.State.VERIFIED, "OK", now));
        when(evidence.hasVerifiedClaim(1, 100)).thenReturn(true);
        fixture.change(() -> guard.requireVerifiedClaim(1, 100));
        when(evidence.hasVerifiedClaim(1, 100)).thenReturn(false);
        assertThatThrownBy(() -> fixture.change(() -> guard.requireVerifiedClaim(1, 100)))
                .isInstanceOfSatisfying(ResponseStatusException.class, ex -> assertThat(ex.getStatusCode().value()).isEqualTo(409));
    }
    @Test void unknownOrPendingWorkCannotBeApproved() {
        assertThatThrownBy(() -> fixture.change(() -> guard.requireVerifiedClaim(1, 100))).isInstanceOf(ResponseStatusException.class);
        fixture.write(() -> fixture.jobs.start(1, now));
        fixture.change(() -> fixture.jobs.finish(1, VerificationJobs.State.UNKNOWN, "TIMEOUT", now));
        assertThatThrownBy(() -> fixture.change(() -> guard.requireVerifiedClaim(1, 100))).isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(evidence);
    }
    @Test void guardCannotBeUsedOutsideReviewTransaction() {
        assertThatThrownBy(() -> guard.requireVerifiedClaim(1, 100)).isInstanceOf(IllegalStateException.class);
    }
}
