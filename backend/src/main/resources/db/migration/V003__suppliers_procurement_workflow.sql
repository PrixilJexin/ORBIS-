ALTER TABLE organization ADD COLUMN segregation_of_duties BOOLEAN NOT NULL DEFAULT TRUE;

CREATE TABLE document_sequence (
  tenant_id UUID NOT NULL REFERENCES organization(id),
  doc_type VARCHAR(8) NOT NULL,
  year INT NOT NULL,
  next_value BIGINT NOT NULL,
  PRIMARY KEY (tenant_id, doc_type, year)
);

CREATE TABLE supplier (
  id UUID PRIMARY KEY,
  tenant_id UUID NOT NULL REFERENCES organization(id),
  code VARCHAR(32) NOT NULL,
  legal_name VARCHAR(200) NOT NULL,
  trading_name VARCHAR(200),
  contact_person VARCHAR(200),
  email VARCHAR(254),
  phone VARCHAR(40),
  address VARCHAR(500),
  country CHAR(2),
  vat_id VARCHAR(32),
  payment_terms VARCHAR(64),
  bank_account_ref VARCHAR(64),
  category VARCHAR(64),
  status VARCHAR(16) NOT NULL CHECK (status IN ('ACTIVE','INACTIVE','BLOCKED','ARCHIVED')),
  notes TEXT,
  archived_at TIMESTAMPTZ,
  created_at TIMESTAMPTZ NOT NULL,
  updated_at TIMESTAMPTZ NOT NULL,
  version BIGINT NOT NULL DEFAULT 0,
  UNIQUE (tenant_id, code),
  UNIQUE (tenant_id, id)
);
CREATE INDEX ix_supplier_name ON supplier (tenant_id, lower(legal_name));

CREATE TABLE purchase_requisition (
  id UUID PRIMARY KEY,
  tenant_id UUID NOT NULL REFERENCES organization(id),
  number VARCHAR(32) NOT NULL,
  requester_id UUID NOT NULL REFERENCES app_user(id),
  department VARCHAR(100) NOT NULL,
  justification TEXT NOT NULL,
  priority VARCHAR(8) NOT NULL CHECK (priority IN ('LOW','MEDIUM','HIGH','URGENT')),
  status VARCHAR(32) NOT NULL CHECK (status IN ('DRAFT','SUBMITTED','UNDER_REVIEW','APPROVED','REJECTED','CANCELLED','CONVERTED_TO_PURCHASE_ORDER')),
  required_date DATE NOT NULL,
  currency CHAR(3) NOT NULL,
  total_estimate NUMERIC(19,4) NOT NULL,
  rejection_reason TEXT,
  created_at TIMESTAMPTZ NOT NULL,
  updated_at TIMESTAMPTZ NOT NULL,
  version BIGINT NOT NULL DEFAULT 0,
  UNIQUE (tenant_id, number),
  UNIQUE (tenant_id, id)
);
CREATE INDEX ix_req_tenant_status ON purchase_requisition (tenant_id, status, created_at DESC);
CREATE INDEX ix_req_requester ON purchase_requisition (tenant_id, requester_id);

CREATE TABLE requisition_line (
  id UUID PRIMARY KEY,
  tenant_id UUID NOT NULL,
  requisition_id UUID NOT NULL,
  line_no INT NOT NULL,
  description VARCHAR(300) NOT NULL,
  sku VARCHAR(64),
  quantity NUMERIC(19,4) NOT NULL CHECK (quantity > 0),
  unit VARCHAR(16) NOT NULL,
  estimated_unit_cost NUMERIC(19,4) NOT NULL CHECK (estimated_unit_cost >= 0),
  FOREIGN KEY (tenant_id, requisition_id) REFERENCES purchase_requisition (tenant_id, id) ON DELETE CASCADE
);
CREATE INDEX ix_req_line_req ON requisition_line (requisition_id);

CREATE TABLE requisition_comment (
  id UUID PRIMARY KEY,
  tenant_id UUID NOT NULL,
  requisition_id UUID NOT NULL,
  user_id UUID NOT NULL REFERENCES app_user(id),
  text TEXT NOT NULL,
  created_at TIMESTAMPTZ NOT NULL,
  updated_at TIMESTAMPTZ NOT NULL,
  version BIGINT NOT NULL DEFAULT 0,
  FOREIGN KEY (tenant_id, requisition_id) REFERENCES purchase_requisition (tenant_id, id) ON DELETE CASCADE
);
CREATE INDEX ix_req_comment_req ON requisition_comment (requisition_id, created_at);

CREATE TABLE purchase_order (
  id UUID PRIMARY KEY,
  tenant_id UUID NOT NULL REFERENCES organization(id),
  number VARCHAR(32) NOT NULL,
  supplier_id UUID NOT NULL,
  requisition_id UUID,
  status VARCHAR(24) NOT NULL CHECK (status IN ('DRAFT','PENDING_APPROVAL','APPROVED','SENT','PARTIALLY_RECEIVED','FULLY_RECEIVED','CLOSED','CANCELLED')),
  order_date DATE NOT NULL,
  expected_delivery_date DATE,
  delivery_address VARCHAR(500),
  currency CHAR(3) NOT NULL,
  payment_terms VARCHAR(64),
  subtotal NUMERIC(19,4) NOT NULL,
  tax_total NUMERIC(19,4) NOT NULL,
  grand_total NUMERIC(19,4) NOT NULL,
  created_by UUID NOT NULL REFERENCES app_user(id),
  sent_at TIMESTAMPTZ,
  created_at TIMESTAMPTZ NOT NULL,
  updated_at TIMESTAMPTZ NOT NULL,
  version BIGINT NOT NULL DEFAULT 0,
  UNIQUE (tenant_id, number),
  UNIQUE (tenant_id, id),
  FOREIGN KEY (tenant_id, supplier_id) REFERENCES supplier (tenant_id, id),
  FOREIGN KEY (tenant_id, requisition_id) REFERENCES purchase_requisition (tenant_id, id)
);
CREATE UNIQUE INDEX ux_po_requisition ON purchase_order (requisition_id) WHERE requisition_id IS NOT NULL;
CREATE INDEX ix_po_tenant_status ON purchase_order (tenant_id, status, created_at DESC);
CREATE INDEX ix_po_supplier ON purchase_order (tenant_id, supplier_id);

CREATE TABLE po_line (
  id UUID PRIMARY KEY,
  tenant_id UUID NOT NULL,
  purchase_order_id UUID NOT NULL,
  line_no INT NOT NULL,
  description VARCHAR(300) NOT NULL,
  sku VARCHAR(64),
  quantity NUMERIC(19,4) NOT NULL CHECK (quantity > 0),
  unit_price NUMERIC(19,4) NOT NULL CHECK (unit_price >= 0),
  tax_rate NUMERIC(7,4) NOT NULL CHECK (tax_rate >= 0),
  line_subtotal NUMERIC(19,4) NOT NULL,
  line_tax NUMERIC(19,4) NOT NULL,
  line_total NUMERIC(19,4) NOT NULL,
  FOREIGN KEY (tenant_id, purchase_order_id) REFERENCES purchase_order (tenant_id, id) ON DELETE CASCADE
);
CREATE INDEX ix_po_line_po ON po_line (purchase_order_id);

CREATE TABLE status_history (
  id UUID PRIMARY KEY,
  tenant_id UUID NOT NULL REFERENCES organization(id),
  entity_type VARCHAR(24) NOT NULL,
  entity_id UUID NOT NULL,
  from_status VARCHAR(32),
  to_status VARCHAR(32) NOT NULL,
  user_id UUID NOT NULL,
  comment TEXT,
  created_at TIMESTAMPTZ NOT NULL,
  updated_at TIMESTAMPTZ NOT NULL,
  version BIGINT NOT NULL DEFAULT 0
);
CREATE INDEX ix_status_history ON status_history (tenant_id, entity_type, entity_id, created_at);

CREATE TABLE workflow_definition (
  id UUID PRIMARY KEY,
  tenant_id UUID NOT NULL REFERENCES organization(id),
  entity_type VARCHAR(24) NOT NULL CHECK (entity_type IN ('REQUISITION','PURCHASE_ORDER')),
  name VARCHAR(100) NOT NULL,
  min_amount NUMERIC(19,4) NOT NULL CHECK (min_amount >= 0),
  created_at TIMESTAMPTZ NOT NULL,
  updated_at TIMESTAMPTZ NOT NULL,
  version BIGINT NOT NULL DEFAULT 0,
  UNIQUE (tenant_id, entity_type, min_amount)
);
CREATE TABLE workflow_step_def (
  definition_id UUID NOT NULL REFERENCES workflow_definition(id) ON DELETE CASCADE,
  step_no INT NOT NULL,
  role VARCHAR(32) NOT NULL,
  deadline_hours INT NOT NULL CHECK (deadline_hours > 0),
  PRIMARY KEY (definition_id, step_no)
);

CREATE TABLE workflow_instance (
  id UUID PRIMARY KEY,
  tenant_id UUID NOT NULL REFERENCES organization(id),
  entity_type VARCHAR(24) NOT NULL,
  entity_id UUID NOT NULL,
  entity_ref VARCHAR(64) NOT NULL,
  status VARCHAR(16) NOT NULL CHECK (status IN ('PENDING','APPROVED','REJECTED','CANCELLED','INFO_REQUESTED')),
  submitter_id UUID NOT NULL REFERENCES app_user(id),
  amount NUMERIC(19,4) NOT NULL,
  currency CHAR(3) NOT NULL,
  definition_name VARCHAR(100) NOT NULL,
  completed_at TIMESTAMPTZ,
  created_at TIMESTAMPTZ NOT NULL,
  updated_at TIMESTAMPTZ NOT NULL,
  version BIGINT NOT NULL DEFAULT 0
);
CREATE INDEX ix_wf_instance_entity ON workflow_instance (tenant_id, entity_type, entity_id, created_at DESC);

CREATE TABLE approval_task (
  id UUID PRIMARY KEY,
  tenant_id UUID NOT NULL REFERENCES organization(id),
  instance_id UUID NOT NULL REFERENCES workflow_instance(id),
  step_no INT NOT NULL,
  role VARCHAR(32) NOT NULL,
  status VARCHAR(16) NOT NULL CHECK (status IN ('WAITING','PENDING','APPROVED','REJECTED','CANCELLED')),
  delegated_to UUID REFERENCES app_user(id),
  decided_by UUID REFERENCES app_user(id),
  decided_at TIMESTAMPTZ,
  comment TEXT,
  deadline_hours INT NOT NULL,
  due_at TIMESTAMPTZ,
  created_at TIMESTAMPTZ NOT NULL,
  updated_at TIMESTAMPTZ NOT NULL,
  version BIGINT NOT NULL DEFAULT 0,
  UNIQUE (instance_id, step_no)
);
CREATE INDEX ix_task_inbox ON approval_task (tenant_id, status, role);
