-- Source only: rehearse V8/V9 explicitly on the approved test target before enabling.
-- No backfill/enqueue of legacy payments, no status or stock changes.
CREATE TABLE public.payment_verification_jobs (
    payment_id bigint NOT NULL,
    request_key varchar(100) NOT NULL,
    state varchar(32) NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    started_at timestamp(6) with time zone,
    finished_at timestamp(6) with time zone,
    result_code varchar(64),
    CONSTRAINT payment_verification_jobs_pkey PRIMARY KEY (payment_id),
    CONSTRAINT fk_verification_job_payment FOREIGN KEY (payment_id) REFERENCES public.payments(id),
    CONSTRAINT uk_verification_job_request UNIQUE (request_key),
    CONSTRAINT ck_verification_job_state CHECK
        (state IN ('QUEUED','IN_PROGRESS','VERIFIED','REJECTED','UNKNOWN','STALE')),
    CONSTRAINT ck_verification_job_time CHECK (
        (state='QUEUED' AND started_at IS NULL AND finished_at IS NULL AND result_code IS NULL) OR
        (state='IN_PROGRESS' AND started_at IS NOT NULL AND started_at >= created_at
            AND finished_at IS NULL AND result_code IS NULL) OR
        (state IN ('VERIFIED','REJECTED','UNKNOWN','STALE') AND started_at IS NOT NULL AND started_at >= created_at
            AND finished_at IS NOT NULL AND finished_at >= started_at
            AND result_code IS NOT NULL AND LENGTH(TRIM(result_code)) > 0))
);
CREATE INDEX ix_verification_jobs_pending ON public.payment_verification_jobs(state,created_at,payment_id);
-- There is deliberately no lease takeover or automatic replay of IN_PROGRESS /
-- UNKNOWN jobs: a crashed worker may already have consumed provider quota.
