CREATE TABLE api_key (
  id UUID PRIMARY KEY,
  tenant_id UUID NOT NULL REFERENCES organization(id),
  name VARCHAR(100) NOT NULL,
  key_prefix VARCHAR(16) NOT NULL UNIQUE,
  key_hash VARCHAR(64) NOT NULL,
  scopes VARCHAR(300) NOT NULL,
  created_by UUID NOT NULL REFERENCES app_user(id),
  expires_at TIMESTAMPTZ,
  last_used_at TIMESTAMPTZ,
  revoked_at TIMESTAMPTZ,
  created_at TIMESTAMPTZ NOT NULL,
  updated_at TIMESTAMPTZ NOT NULL,
  version BIGINT NOT NULL DEFAULT 0
);
CREATE INDEX ix_api_key_tenant ON api_key (tenant_id, created_at DESC);

CREATE TABLE webhook_endpoint (
  id UUID PRIMARY KEY,
  tenant_id UUID NOT NULL REFERENCES organization(id),
  url VARCHAR(500) NOT NULL,
  description VARCHAR(200),
  secret_encrypted VARCHAR(400) NOT NULL,
  events VARCHAR(1000) NOT NULL,
  active BOOLEAN NOT NULL DEFAULT TRUE,
  created_by UUID NOT NULL REFERENCES app_user(id),
  created_at TIMESTAMPTZ NOT NULL,
  updated_at TIMESTAMPTZ NOT NULL,
  version BIGINT NOT NULL DEFAULT 0
);
CREATE INDEX ix_webhook_endpoint_tenant ON webhook_endpoint (tenant_id, active);

-- Outbox: rows are written in the same transaction as the business change that caused the event.
CREATE TABLE webhook_delivery (
  id UUID PRIMARY KEY,
  tenant_id UUID NOT NULL REFERENCES organization(id),
  endpoint_id UUID NOT NULL REFERENCES webhook_endpoint(id) ON DELETE CASCADE,
  event VARCHAR(64) NOT NULL,
  payload TEXT NOT NULL,
  status VARCHAR(12) NOT NULL CHECK (status IN ('PENDING','DELIVERED','FAILED')),
  attempts INT NOT NULL DEFAULT 0,
  next_attempt_at TIMESTAMPTZ NOT NULL,
  last_status_code INT,
  last_error VARCHAR(500),
  delivered_at TIMESTAMPTZ,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_webhook_delivery_due ON webhook_delivery (next_attempt_at) WHERE status = 'PENDING';
CREATE INDEX ix_webhook_delivery_endpoint ON webhook_delivery (tenant_id, endpoint_id, created_at DESC);

CREATE TABLE integration_log (
  id UUID PRIMARY KEY,
  tenant_id UUID NOT NULL REFERENCES organization(id),
  source VARCHAR(16) NOT NULL CHECK (source IN ('WEBHOOK','SAP','API_KEY')),
  reference VARCHAR(100),
  success BOOLEAN NOT NULL,
  status_code INT,
  message VARCHAR(500),
  duration_ms INT,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_integration_log_tenant ON integration_log (tenant_id, created_at DESC);
