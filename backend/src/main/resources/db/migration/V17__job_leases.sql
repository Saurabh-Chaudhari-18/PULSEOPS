-- PulseOps V17: job leases — at most one backend instance runs each background job at a time.
--
-- Not tenant data (no organization_id): one row per job name saying which instance holds it and
-- until when. Times come from the database clock, so instances need not agree on time.
CREATE TABLE job_leases (
    name        text PRIMARY KEY CHECK (name ~ '^[a-z][a-z0-9_.-]{1,63}$'),
    holder      text NOT NULL CHECK (length(holder) BETWEEN 1 AND 200),
    acquired_at timestamptz NOT NULL,
    expires_at  timestamptz NOT NULL
);
