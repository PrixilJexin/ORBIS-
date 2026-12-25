-- Supplier credit notes against an approved or paid invoice (price corrections, returns, damage).
-- Purely financial: they reduce what is owed to the supplier and never change three-way-matching quantities.
CREATE TABLE credit_note (
  id UUID PRIMARY KEY,
  tenant_id UUID NOT NULL REFERENCES organization(id),
  number VARCHAR(32) NOT NULL,
  invoice_id UUID NOT NULL,
  supplier_id UUID NOT NULL,
  purchase_order_id UUID NOT NULL,
  supplier_credit_number VARCHAR(100) NOT NULL,
  supplier_credit_key VARCHAR(100) NOT NULL,
  credit_date DATE NOT NULL,
  reason VARCHAR(24) NOT NULL CHECK (reason IN ('PRICE_CORRECTION','RETURN','DAMAGED','OTHER')),
  currency CHAR(3) NOT NULL,
  subtotal NUMERIC(19,2) NOT NULL DEFAULT 0,
  tax_total NUMERIC(19,2) NOT NULL DEFAULT 0,
  grand_total NUMERIC(19,2) NOT NULL DEFAULT 0,
  status VARCHAR(24) NOT NULL CHECK (status IN ('DRAFT','PENDING_APPROVAL','APPROVED','SETTLED','CANCELLED')),
  notes VARCHAR(2000),
  created_by UUID NOT NULL REFERENCES app_user(id),
  decided_by UUID REFERENCES app_user(id),
  decision_comment VARCHAR(1000),
  settlement_reference VARCHAR(100),
  settled_at DATE,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  version BIGINT NOT NULL DEFAULT 0,
  UNIQUE (tenant_id, number),
  UNIQUE (tenant_id, id),
  FOREIGN KEY (tenant_id, invoice_id) REFERENCES invoice(tenant_id, id),
  FOREIGN KEY (tenant_id, supplier_id) REFERENCES supplier(tenant_id, id),
  FOREIGN KEY (tenant_id, purchase_order_id) REFERENCES purchase_order(tenant_id, id)
);
CREATE UNIQUE INDEX ux_credit_note_supplier_number ON credit_note (tenant_id, supplier_id, supplier_credit_key) WHERE status <> 'CANCELLED';
CREATE INDEX ix_credit_note_invoice ON credit_note (tenant_id, invoice_id);
CREATE INDEX ix_credit_note_status ON credit_note (tenant_id, status, created_at DESC);

CREATE TABLE credit_note_line (
  id UUID PRIMARY KEY,
  tenant_id UUID NOT NULL REFERENCES organization(id),
  credit_note_id UUID NOT NULL REFERENCES credit_note(id) ON DELETE CASCADE,
  line_no INT NOT NULL,
  invoice_line_id UUID NOT NULL REFERENCES invoice_line(id),
  description VARCHAR(500) NOT NULL,
  quantity NUMERIC(19,4) NOT NULL CHECK (quantity > 0),
  unit_price NUMERIC(19,4) NOT NULL CHECK (unit_price > 0),
  tax_rate NUMERIC(5,2) NOT NULL CHECK (tax_rate >= 0),
  line_subtotal NUMERIC(19,2) NOT NULL,
  line_tax NUMERIC(19,2) NOT NULL,
  line_total NUMERIC(19,2) NOT NULL,
  UNIQUE (credit_note_id, line_no) DEFERRABLE INITIALLY DEFERRED
);
CREATE INDEX ix_credit_note_line_invoice_line ON credit_note_line (tenant_id, invoice_line_id);
