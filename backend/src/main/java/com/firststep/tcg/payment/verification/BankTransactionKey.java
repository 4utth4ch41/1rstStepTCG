package com.firststep.tcg.payment.verification;

/**
 * Provider-independent identity supplied by a trusted adapter, not by a customer.
 * The issuer/network namespace and reference scope must be confirmed before a
 * real adapter is enabled. Do not use a provider request ID or masked account.
 */
public record BankTransactionKey(String network, String reference) {
    public BankTransactionKey {
        network = text(network, 64);
        reference = text(reference, 200);
    }

    static String text(String value, int max) {
        if (value == null || value.isBlank() || !value.equals(value.strip()) || value.length() > max
                || value.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Invalid verification identifier");
        }
        // References are opaque and case-sensitive; no unconfirmed normalization.
        return value;
    }

    @Override public String toString() { return "BankTransactionKey[redacted]"; }
}
