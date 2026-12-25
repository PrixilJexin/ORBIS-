ALTER TABLE organization ADD COLUMN price_tolerance_percent NUMERIC(5,2) NOT NULL DEFAULT 2.00 CHECK (price_tolerance_percent >= 0 AND price_tolerance_percent <= 100);

ALTER TABLE workflow_definition DROP CONSTRAINT workflow_definition_entity_type_check;
ALTER TABLE workflow_definition ADD CONSTRAINT workflow_definition_entity_type_check CHECK (entity_type IN ('REQUISITION','PURCHASE_ORDER','INVOICE'));

CREATE TABLE invoice (
  id UUID PRIMARY KEY,
  tenant_id UUID NOT NULL REFERENCES organization(id),
  number VARCHAR(32) NOT NULL,
  supplier_id UUID NOT NULL,
  purchase_order_id UUID NOT NULL,
  supplier_invoice_number VARCHAR(100) NOT NULL,
  supplier_invoice_key VARCHAR(100) NOT NULL,
  invoice_date DATE NOT NULL,
  due_date DATE NOT NULL,
  currency CHAR(3) NOT NULL,
  subtotal NUMERIC(19,2) NOT NULL,
  tax_total NUMERIC(19,2) NOT NULL,
  grand_total NUMERIC(19,2) NOT NULL,
  declared_total NUMERIC(19,2),
  status VARCHAR(24) NOT NULL CHECK (status IN ('DRAFT','MATCH_EXCEPTION','PENDING_APPROVAL','APPROVED','PAID','CANCELLED')),
  notes VARCHAR(1000),
  created_by UUID NOT NULL REFERENCES app_user(id),
  payment_reference VARCHAR(100),
  paid_at DATE,
  created_at TIMESTAMPTZ NOT NULL,
  updated_at TIMESTAMPTZ NOT NULL,
  version BIGINT NOT NULL DEFAULT 0,
  UNIQUE (tenant_id, number),
  UNIQUE (tenant_id, id),
  FOREIGN KEY (tenant_id, supplier_id) REFERENCES supplier (tenant_id, id),
  FOREIGN KEY (tenant_id, purchase_order_id) REFERENCES purchase_order (tenant_id, id)
);
-- One live invoice per supplier invoice number (a cancelled one frees the number again).
CREATE UNIQUE INDEX ux_invoice_supplier_number ON invoice (tenant_id, supplier_id, supplier_invoice_key) WHERE status <> 'CANCELLED';
CREATE INDEX ix_invoice_status ON invoice (tenant_id, status, created_at DESC);
CREATE INDEX ix_invoice_po ON invoice (tenant_id, purchase_order_id);
CREATE INDEX ix_invoice_supplier ON invoice (tenant_id, supplier_id, created_at DESC);

CREATE TABLE invoice_line (
  id UUID PRIMARY KEY,
  tenant_id UUID NOT NULL REFERENCES organization(id),
  invoice_id UUID NOT NULL REFERENCES invoice(id) ON DELETE CASCADE,
  line_no INT NOT NULL,
  po_line_id UUID NOT NULL REFERENCES po_line(id),
  description VARCHAR(500) NOT NULL,
  quantity NUMERIC(19,4) NOT NULL CHECK (quantity > 0),
  unit_price NUMERIC(19,4) NOT NULL CHECK (unit_price >= 0),
  tax_rate NUMERIC(5,2) NOT NULL CHECK (tax_rate >= 0),
  line_subtotal NUMERIC(19,2) NOT NULL,
  line_tax NUMERIC(19,2) NOT NULL,
  line_total NUMERIC(19,2) NOT NULL,
  UNIQUE (invoice_id, line_no) DEFERRABLE INITIALLY DEFERRED
);
CREATE INDEX ix_invoice_line_po_line ON invoice_line (tenant_id, po_line_id);

CREATE TABLE invoice_exception (
  id UUID PRIMARY KEY,
  tenant_id UUID NOT NULL REFERENCES organization(id),
  invoice_id UUID NOT NULL REFERENCES invoice(id) ON DELETE CASCADE,
  code VARCHAR(40) NOT NULL,
  po_line_id UUID,
  message VARCHAR(500) NOT NULL,
  status VARCHAR(16) NOT NULL CHECK (status IN ('OPEN','OVERRIDDEN','RESOLVED')),
  resolved_by UUID REFERENCES app_user(id),
  resolution_note VARCHAR(500),
  resolved_at TIMESTAMPTZ,
  created_at TIMESTAMPTZ NOT NULL,
  updated_at TIMESTAMPTZ NOT NULL,
  version BIGINT NOT NULL DEFAULT 0
);
CREATE INDEX ix_invoice_exception_invoice ON invoice_exception (tenant_id, invoice_id);

CREATE TABLE attachment (
  id UUID PRIMARY KEY,
  tenant_id UUID NOT NULL REFERENCES organization(id),
  owner_type VARCHAR(24) NOT NULL CHECK (owner_type IN ('INVOICE','GOODS_RECEIPT','REQUISITION')),
  owner_id UUID NOT NULL,
  filename VARCHAR(200) NOT NULL,
  content_type VARCHAR(100) NOT NULL,
  size_bytes BIGINT NOT NULL CHECK (size_bytes > 0),
  sha256 VARCHAR(64) NOT NULL,
  storage_key VARCHAR(200) NOT NULL UNIQUE,
  uploaded_by UUID NOT NULL REFERENCES app_user(id),
  created_at TIMESTAMPTZ NOT NULL,
  updated_at TIMESTAMPTZ NOT NULL,
  version BIGINT NOT NULL DEFAULT 0
);
CREATE INDEX ix_attachment_owner ON attachment (tenant_id, owner_type, owner_id, created_at);
