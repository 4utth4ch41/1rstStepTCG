
-- V7: Support payment submission history.
-- One order can have multiple payment attempts.

-- 1. Add review information.
ALTER TABLE public.payments
    ADD COLUMN attempt_number integer,
    ADD COLUMN reviewed_at timestamptz,
    ADD COLUMN reviewed_by_account_id bigint,
    ADD COLUMN rejection_reason varchar(1000);

-- 2. Preserve existing payment records as attempt #1.
-- Safe for the current schema, which allows one payment per order.
UPDATE public.payments
SET attempt_number = 1
WHERE attempt_number IS NULL;

ALTER TABLE public.payments
    ALTER COLUMN attempt_number SET NOT NULL;

-- 3. Replace one-payment-per-order uniqueness.
ALTER TABLE public.payments
    DROP CONSTRAINT uk_payments_order;

ALTER TABLE public.payments
    ADD CONSTRAINT uk_payments_order_attempt
        UNIQUE (order_id, attempt_number),
    ADD CONSTRAINT ck_payments_attempt_positive
        CHECK (attempt_number > 0),
    ADD CONSTRAINT fk_payments_reviewer
        FOREIGN KEY (reviewed_by_account_id)
        REFERENCES public.accounts(id);

-- 4. Add payment review statuses.
ALTER TABLE public.payments
    DROP CONSTRAINT ck_payments_status;

ALTER TABLE public.payments
    ADD CONSTRAINT ck_payments_status
        CHECK (status IN (
            'PENDING_REVIEW',
            'APPROVED',
            'REJECTED'
        ));

-- 5. Require review information for reviewed payments.
ALTER TABLE public.payments
    ADD CONSTRAINT ck_payments_review_state
        CHECK (
            (
                status = 'PENDING_REVIEW'
                AND reviewed_at IS NULL
                AND reviewed_by_account_id IS NULL
                AND rejection_reason IS NULL
            )
            OR
            (
                status = 'APPROVED'
                AND reviewed_at IS NOT NULL
                AND reviewed_by_account_id IS NOT NULL
                AND rejection_reason IS NULL
            )
            OR
            (
                status = 'REJECTED'
                AND reviewed_at IS NOT NULL
                AND reviewed_by_account_id IS NOT NULL
                AND NULLIF(TRIM(rejection_reason), '') IS NOT NULL
            )
        );

-- 6. Only one pending payment per order.
CREATE UNIQUE INDEX ux_payments_one_pending_per_order
    ON public.payments(order_id)
    WHERE status = 'PENDING_REVIEW';

-- 7. Fast lookup of payment history.
CREATE INDEX ix_payments_order_attempt
    ON public.payments(order_id, attempt_number DESC);


-- 8. Support new order statuses for payment review.
ALTER TABLE public.orders
    DROP CONSTRAINT ck_orders_status;

ALTER TABLE public.orders
    ADD CONSTRAINT ck_orders_status
        CHECK (status IN (
            'PENDING_PAYMENT',
            'PAYMENT_REVIEW',
            'PAYMENT_REJECTED',
            'PAID',
            'CANCELLED',
            'EXPIRED'
        ));

-- 9. Preserve stock for active or paid orders.
ALTER TABLE public.orders
    DROP CONSTRAINT ck_orders_stock_recovery;

ALTER TABLE public.orders
    ADD CONSTRAINT ck_orders_stock_recovery
        CHECK (
            (
                status IN (
                    'PENDING_PAYMENT',
                    'PAYMENT_REVIEW',
                    'PAYMENT_REJECTED',
                    'PAID'
                )
                AND stock_restored_at IS NULL
            )
            OR
            (
                status IN ('CANCELLED', 'EXPIRED')
                AND stock_restored_at IS NOT NULL
            )
        );
