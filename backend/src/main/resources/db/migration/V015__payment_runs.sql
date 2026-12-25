-- Bank details for paying suppliers by credit transfer, and payment runs.
ALTER TABLE supplier ADD COLUMN iban VARCHAR(34);
ALTER TABLE supplier ADD COLUMN bic VARCHAR(11);
ALTER TABLE organization ADD COLUMN iban VARCHAR(34);
ALTER TABLE organization ADD COLUMN bic VARCHAR(11);

-- A batch of approved invoices paid together: the bank file is generated from it, and confirming it marks the invoices paid.
CREATE TABLE payment_run (
  id UUID PRIMARY KEY,
  tenant_id UUID NOT NULL REFERENCES organization(id),
  number VARCHAR(32) NOT NULL,
  status VARCHAR(16) NOT NULL CHECK (status IN ('DRAFT','CONFIRMED','CANCELLED')),
  execution_date DATE NOT NULL,
  currency CHAR(3) NOT NULL,
  total NUMERIC(19,2) NOT NULL CHECK (total > 0),
  item_count INT NOT NULL CHECK (item_count > 0),
  debtor_name VARCHAR(200) NOT NULL,
  debtor_iban VARCHAR(34) NOT NULL,
  debtor_bic VARCHAR(11),
  created_by UUID NOT NULL REFERENCES app_user(id),
  confirmed_by UUID REFERENCES app_user(id),
  confirmed_at TIMESTAMPTZ,
  exported_at TIMESTAMPTZ,
  created_at TIMESTAMPTZ NOT NULL,
  updated_at TIMESTAMPTZ NOT NULL,
  version BIGINT NOT NULL DEFAULT 0,
  UNIQUE (tenant_id, number),
  UNIQUE (tenant_id, id)
);
CREATE INDEX ix_payment_run_status ON payment_run (tenant_id, status, created_at DESC);

CREATE TABLE payment_run_item (
  id UUID PRIMARY KEY,
  tenant_id UUID NOT NULL REFERENCES organization(id),
  run_id UUID NOT NULL,
  invoice_id UUID NOT NULL,
  supplier_id UUID NOT NULL,
  -- what the bank file says, frozen when the run was created
  amount NUMERIC(19,2) NOT NULL CHECK (amount > 0),
  end_to_end_id VARCHAR(35) NOT NULL,
  remittance VARCHAR(140) NOT NULL,
  creditor_name VARCHAR(200) NOT NULL,
  creditor_iban VARCHAR(34) NOT NULL,
  creditor_bic VARCHAR(11),
  -- false once the run is cancelled, which frees the invoice for another run
  active BOOLEAN NOT NULL DEFAULT TRUE,
  FOREIGN KEY (tenant_id, run_id) REFERENCES payment_run (tenant_id, id),
  FOREIGN KEY (tenant_id, invoice_id) REFERENCES invoice (tenant_id, id),
  FOREIGN KEY (tenant_id, supplier_id) REFERENCES supplier (tenant_id, id)
);
-- An invoice can be in at most one run that is not cancelled.
CREATE UNIQUE INDEX ux_payment_run_item_invoice ON payment_run_item (tenant_id, invoice_id) WHERE active;
CREATE INDEX ix_payment_run_item_run ON payment_run_item (tenant_id, run_id);
