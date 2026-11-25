ALTER TABLE public.orders ADD COLUMN expires_at timestamp(6) with time zone;
ALTER TABLE public.orders ADD COLUMN stock_restored_at timestamp(6) with time zone;

-- Legacy orders keep their current status and stock. Grant at least ten minutes
-- from migration time; no implicit cancellation or inventory update in this script.
UPDATE public.orders
SET expires_at = GREATEST(created_at + INTERVAL '10 minutes', CURRENT_TIMESTAMP + INTERVAL '10 minutes')
WHERE expires_at IS NULL;

ALTER TABLE public.orders ALTER COLUMN expires_at SET NOT NULL;
ALTER TABLE public.orders DROP CONSTRAINT ck_orders_status;
ALTER TABLE public.orders
    ADD CONSTRAINT ck_orders_status CHECK (status IN ('PENDING_PAYMENT', 'CANCELLED', 'EXPIRED')),
    ADD CONSTRAINT ck_orders_deadline CHECK (expires_at > created_at),
    ADD CONSTRAINT ck_orders_stock_recovery CHECK (
        (status = 'PENDING_PAYMENT' AND stock_restored_at IS NULL) OR
        (status IN ('CANCELLED', 'EXPIRED') AND stock_restored_at IS NOT NULL)
    );
CREATE INDEX ix_orders_status_expires ON public.orders(status, expires_at, id);
