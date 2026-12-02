-- Foundation only. Do not apply automatically; inspect V7/schema drift first.
-- No existing payment is backfilled as verified and no order/status/stock is changed.
-- This redundant unique key supports a composite FK binding evidence to its real order.
ALTER TABLE public.payments ADD CONSTRAINT uk_payments_id_order UNIQUE (id, order_id);

CREATE TABLE public.payment_verification_attempts (
    payment_id bigint NOT NULL,
    order_id bigint NOT NULL,
    attempt_number integer NOT NULL,
    request_key varchar(100) NOT NULL,
    request_fingerprint varchar(64) NOT NULL,
    provider varchar(64) NOT NULL,
    expected_amount numeric(30,2) NOT NULL,
    expected_receiver_id varchar(100) NOT NULL,
    receiver_config_version varchar(64) NOT NULL,
    slip_sha256 varchar(64) NOT NULL,
    status varchar(32) NOT NULL,
    started_at timestamp(6) with time zone NOT NULL,
    finished_at timestamp(6) with time zone,
    result_code varchar(64),
    bank_network varchar(64),
    bank_reference varchar(200),
    verified_amount numeric(30,2),
    verified_currency varchar(3),
    verified_receiver_id varchar(100),
    transferred_at timestamp(6) with time zone,
    CONSTRAINT payment_verification_attempts_pkey PRIMARY KEY (payment_id, attempt_number),
    CONSTRAINT fk_verification_payment_order FOREIGN KEY (payment_id, order_id)
        REFERENCES public.payments(id, order_id),
    CONSTRAINT uk_verification_request UNIQUE (payment_id, request_key),
    CONSTRAINT uk_verification_claim_evidence UNIQUE
        (payment_id, attempt_number, order_id, bank_network, bank_reference, status),
    CONSTRAINT ck_verification_number CHECK (attempt_number > 0),
    CONSTRAINT ck_verification_amount CHECK (expected_amount >= 0),
    CONSTRAINT ck_verification_status CHECK
        (status IN ('IN_PROGRESS', 'VERIFIED', 'REJECTED', 'RETRYABLE_ERROR', 'UNKNOWN')),
    CONSTRAINT ck_verification_completion CHECK (
        (status = 'IN_PROGRESS' AND finished_at IS NULL AND result_code IS NULL) OR
        (status <> 'IN_PROGRESS' AND finished_at IS NOT NULL AND finished_at >= started_at
            AND result_code IS NOT NULL AND LENGTH(TRIM(result_code)) > 0)),
    CONSTRAINT ck_verification_evidence CHECK (
        (status = 'VERIFIED' AND bank_network IS NOT NULL AND LENGTH(TRIM(bank_network)) > 0
            AND bank_reference IS NOT NULL AND LENGTH(TRIM(bank_reference)) > 0
            AND verified_amount IS NOT NULL AND verified_amount = expected_amount
            AND verified_currency IS NOT NULL AND verified_currency = 'THB'
            AND verified_receiver_id IS NOT NULL AND verified_receiver_id = expected_receiver_id
            AND transferred_at IS NOT NULL) OR
        (status <> 'VERIFIED' AND bank_network IS NULL AND bank_reference IS NULL
            AND verified_amount IS NULL AND verified_currency IS NULL AND verified_receiver_id IS NULL AND transferred_at IS NULL))
);
CREATE INDEX ix_verification_order ON public.payment_verification_attempts(order_id);
CREATE INDEX ix_verification_status_time ON public.payment_verification_attempts(status, started_at);

-- One trusted bank transaction can belong to ONE order globally, across providers.
-- Keep claims after rejection/cancellation; never automatically release/reassign them.
CREATE TABLE public.bank_transaction_claims (
    bank_network varchar(64) NOT NULL,
    bank_reference varchar(200) NOT NULL,
    order_id bigint NOT NULL,
    payment_id bigint NOT NULL,
    attempt_number integer NOT NULL,
    verification_status varchar(32) NOT NULL,
    claimed_at timestamp(6) with time zone NOT NULL,
    CONSTRAINT bank_transaction_claims_pkey PRIMARY KEY (bank_network, bank_reference),
    CONSTRAINT ck_claim_verified CHECK (verification_status = 'VERIFIED'),
    CONSTRAINT fk_claim_verified_evidence FOREIGN KEY
        (payment_id, attempt_number, order_id, bank_network, bank_reference, verification_status)
        REFERENCES public.payment_verification_attempts
        (payment_id, attempt_number, order_id, bank_network, bank_reference, status)
);
CREATE INDEX ix_bank_claim_order ON public.bank_transaction_claims(order_id);

-- Runtime database grants, retention/immutability enforcement, provider identity
-- scope, and PostgreSQL rehearsal require separate review before enabling writes.
