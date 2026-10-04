-- Token buckets for the rate limits that must hold across every instance:
-- login/registration attempts and AI requests. The whole check-and-take is a
-- single INSERT ... ON CONFLICT DO UPDATE statement (see PostgresRateLimiter),
-- so it is atomic without explicit locking.

CREATE TABLE rate_limit_buckets (
    bucket_key  varchar(200)     PRIMARY KEY,
    tokens      double precision NOT NULL,
    updated_at  timestamptz      NOT NULL
);

CREATE INDEX rate_limit_buckets_updated_idx ON rate_limit_buckets (updated_at);
