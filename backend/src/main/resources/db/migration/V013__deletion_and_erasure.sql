-- Deleting an organization: access ends at once, data is purged after a grace period (restorable until then).
ALTER TABLE organization DROP CONSTRAINT organization_status_check;
ALTER TABLE organization ADD CONSTRAINT organization_status_check CHECK (status IN ('ACTIVE','SUSPENDED','DELETION_PENDING'));
ALTER TABLE organization ADD COLUMN deletion_requested_at TIMESTAMPTZ;
ALTER TABLE organization ADD COLUMN purge_after TIMESTAMPTZ;
CREATE INDEX ix_organization_purge ON organization (purge_after) WHERE status = 'DELETION_PENDING';

-- Erasing a person: the account stays (records point at it) but carries no personal data.
ALTER TABLE app_user ADD COLUMN erased_at TIMESTAMPTZ;

-- The audit log and stock movements stay append-only, with two narrow, explicit exceptions that a transaction must
-- declare for one organization with SET LOCAL:
--   orbis.purge_tenant = <id>  allows DELETE of that organization's rows (purge after the deletion grace period)
--   orbis.erase_tenant = <id>  allows changing only previous_values/new_values of its audit rows (erasing a person)
CREATE OR REPLACE FUNCTION audit_log_immutable() RETURNS trigger AS $$
BEGIN
  IF TG_OP = 'DELETE' AND OLD.tenant_id IS NOT NULL AND OLD.tenant_id::text = current_setting('orbis.purge_tenant', true) THEN
    RETURN OLD;
  END IF;
  IF TG_OP = 'UPDATE' AND OLD.tenant_id IS NOT NULL AND OLD.tenant_id::text = current_setting('orbis.erase_tenant', true)
     AND NEW.id = OLD.id AND NEW.tenant_id = OLD.tenant_id AND NEW.user_id IS NOT DISTINCT FROM OLD.user_id AND NEW.action = OLD.action
     AND NEW.entity_type = OLD.entity_type AND NEW.entity_id IS NOT DISTINCT FROM OLD.entity_id AND NEW.created_at = OLD.created_at
     AND NEW.correlation_id IS NOT DISTINCT FROM OLD.correlation_id THEN
    RETURN NEW;
  END IF;
  RAISE EXCEPTION 'audit_log is append-only';
END;
$$ LANGUAGE plpgsql;

CREATE OR REPLACE FUNCTION append_only() RETURNS trigger AS $$
BEGIN
  IF TG_OP = 'DELETE' AND OLD.tenant_id::text = current_setting('orbis.purge_tenant', true) THEN
    RETURN OLD;
  END IF;
  RAISE EXCEPTION '% is append-only', TG_TABLE_NAME;
END;
$$ LANGUAGE plpgsql;
