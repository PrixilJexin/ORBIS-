ALTER TABLE approval_task ADD COLUMN escalated_at TIMESTAMPTZ;
CREATE INDEX ix_approval_task_overdue ON approval_task (due_at) WHERE status = 'PENDING' AND escalated_at IS NULL;

CREATE TABLE notification (
  id UUID PRIMARY KEY,
  tenant_id UUID NOT NULL REFERENCES organization(id),
  user_id UUID NOT NULL REFERENCES app_user(id),
  type VARCHAR(40) NOT NULL,
  title VARCHAR(200) NOT NULL,
  message VARCHAR(1000) NOT NULL,
  entity_type VARCHAR(40),
  entity_id UUID,
  read_at TIMESTAMPTZ,
  created_at TIMESTAMPTZ NOT NULL,
  updated_at TIMESTAMPTZ NOT NULL,
  version BIGINT NOT NULL DEFAULT 0
);
CREATE INDEX ix_notification_user ON notification (tenant_id, user_id, created_at DESC);
CREATE INDEX ix_notification_unread ON notification (tenant_id, user_id) WHERE read_at IS NULL;
