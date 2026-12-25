CREATE TABLE organization (
  id UUID PRIMARY KEY,
  legal_name VARCHAR(200) NOT NULL,
  country CHAR(2) NOT NULL,
  currency CHAR(3) NOT NULL DEFAULT 'EUR',
  time_zone VARCHAR(64) NOT NULL DEFAULT 'Europe/Berlin',
  tax_id VARCHAR(64),
  address TEXT,
  contact_email VARCHAR(254),
  contact_phone VARCHAR(40),
  status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','SUSPENDED')),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  version BIGINT NOT NULL DEFAULT 0
);

-- tenant_id is NULL only for platform administrators
CREATE TABLE app_user (
  id UUID PRIMARY KEY,
  tenant_id UUID REFERENCES organization(id),
  email VARCHAR(254) NOT NULL,
  password_hash VARCHAR(100) NOT NULL,
  full_name VARCHAR(200) NOT NULL,
  department VARCHAR(100),
  status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','DISABLED','INVITED')),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  version BIGINT NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX ux_app_user_email ON app_user (lower(email));
CREATE INDEX ix_app_user_tenant ON app_user (tenant_id);

CREATE TABLE user_role (
  user_id UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
  role VARCHAR(32) NOT NULL CHECK (role IN ('PLATFORM_ADMIN','ORG_OWNER','PROCUREMENT_MANAGER','DEPARTMENT_MANAGER','FINANCE_MANAGER','WAREHOUSE_MANAGER','EMPLOYEE')),
  PRIMARY KEY (user_id, role)
);

CREATE TABLE refresh_token (
  id UUID PRIMARY KEY,
  user_id UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
  family_id UUID NOT NULL,
  token_hash CHAR(64) NOT NULL UNIQUE,
  expires_at TIMESTAMPTZ NOT NULL,
  rotated_at TIMESTAMPTZ,
  revoked_at TIMESTAMPTZ,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_refresh_family ON refresh_token (family_id);
CREATE INDEX ix_refresh_user ON refresh_token (user_id);

CREATE TABLE audit_log (
  id UUID PRIMARY KEY,
  tenant_id UUID,
  user_id UUID,
  action VARCHAR(64) NOT NULL,
  entity_type VARCHAR(64) NOT NULL,
  entity_id VARCHAR(64),
  previous_values TEXT,
  new_values TEXT,
  correlation_id VARCHAR(64),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_audit_tenant_time ON audit_log (tenant_id, created_at DESC);
CREATE INDEX ix_audit_entity ON audit_log (tenant_id, entity_type, entity_id);

CREATE FUNCTION audit_log_immutable() RETURNS trigger AS $$
BEGIN
  RAISE EXCEPTION 'audit_log is append-only';
END;
$$ LANGUAGE plpgsql;
CREATE TRIGGER trg_audit_log_immutable BEFORE UPDATE OR DELETE ON audit_log
  FOR EACH ROW EXECUTE FUNCTION audit_log_immutable();
