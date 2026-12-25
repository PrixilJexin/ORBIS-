-- Idempotency-Key support: the first response to a mutating request is kept for 24 hours and replayed for retries
-- that carry the same key. Keys are scoped to the user who sent them.
CREATE TABLE idempotency_record (
  user_id UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
  idem_key VARCHAR(255) NOT NULL,
  tenant_id UUID REFERENCES organization(id) ON DELETE CASCADE,
  request_hash CHAR(64) NOT NULL,
  method VARCHAR(8) NOT NULL,
  path VARCHAR(1000) NOT NULL,
  status VARCHAR(12) NOT NULL CHECK (status IN ('IN_PROGRESS','COMPLETED')),
  response_status INT,
  response_content_type VARCHAR(200),
  response_body BYTEA,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  expires_at TIMESTAMPTZ NOT NULL,
  PRIMARY KEY (user_id, idem_key)
);
CREATE INDEX ix_idempotency_expiry ON idempotency_record (expires_at);
