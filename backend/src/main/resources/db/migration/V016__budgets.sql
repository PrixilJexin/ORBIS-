-- Budgets per department and calendar year, in the organization's currency.
CREATE TABLE budget (
  id UUID PRIMARY KEY,
  tenant_id UUID NOT NULL REFERENCES organization(id),
  department VARCHAR(100) NOT NULL,
  department_key VARCHAR(100) NOT NULL,
  year INT NOT NULL CHECK (year BETWEEN 2000 AND 2100),
  amount NUMERIC(19,2) NOT NULL CHECK (amount >= 0),
  currency CHAR(3) NOT NULL,
  created_at TIMESTAMPTZ NOT NULL,
  updated_at TIMESTAMPTZ NOT NULL,
  version BIGINT NOT NULL DEFAULT 0,
  UNIQUE (tenant_id, department_key, year)
);

-- Orders and invoices without an order are charged to a department.
ALTER TABLE purchase_order ADD COLUMN department VARCHAR(100);
UPDATE purchase_order po SET department = r.department FROM purchase_requisition r WHERE r.tenant_id = po.tenant_id AND r.id = po.requisition_id;
ALTER TABLE invoice ADD COLUMN department VARCHAR(100);
CREATE INDEX ix_purchase_order_department ON purchase_order (tenant_id, lower(department), order_date);
CREATE INDEX ix_invoice_department ON invoice (tenant_id, lower(department), invoice_date);

-- Over budget: warn (default) or refuse the submission.
ALTER TABLE organization ADD COLUMN budget_blocking BOOLEAN NOT NULL DEFAULT FALSE;
