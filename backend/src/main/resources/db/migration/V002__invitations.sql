CREATE TABLE invitation (
  id UUID PRIMARY KEY,
  tenant_id UUID NOT NULL REFERENCES organization(id),
  email VARCHAR(254) NOT NULL,
  role VARCHAR(32) NOT NULL CHECK (role <> 'PLATFORM_ADMIN'),
  token_hash CHAR(64) NOT NULL UNIQUE,
  invited_by UUID NOT NULL REFERENCES app_user(id),
  expires_at TIMESTAMPTZ NOT NULL,
  accepted_at TIMESTAMPTZ,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_invitation_tenant ON invitation (tenant_id, created_at DESC);
