package com.firststep.tcg.payment.verification;

import java.time.Duration;
import java.util.concurrent.TimeoutException;

/** No implementation or production mock is registered in M5.1. */
public interface SlipVerificationProvider {
    String id();

    /**
     * Exactly one external attempt. Adapter must enforce bounded connection/read
     * timeouts within this budget and disable implicit HTTP retries. It must map
     * bank currency/receiver/identity explicitly; never infer success on errors.
     */
    SlipVerificationResult verify(SlipVerificationRequest request, Duration timeout) throws TimeoutException;
}
