package com.firststep.tcg.payment.verification;

/** Safe internal conflict; no bank reference or customer data in the exception. */
public final class BankTransactionClaimConflict extends IllegalStateException {
    public BankTransactionClaimConflict() { super("Bank transaction already claimed by another order; reconciliation required"); }
}
