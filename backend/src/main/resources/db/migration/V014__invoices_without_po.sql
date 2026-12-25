-- Invoices without a purchase order (services, utilities, subscriptions).
-- Such an invoice names its supplier directly, its lines carry a spend category instead of an order line,
-- and it skips three-way matching but always goes through invoice approval.
ALTER TABLE invoice ALTER COLUMN purchase_order_id DROP NOT NULL;
ALTER TABLE invoice_line ALTER COLUMN po_line_id DROP NOT NULL;
ALTER TABLE invoice_line ADD COLUMN category VARCHAR(100);
ALTER TABLE invoice_line ADD CONSTRAINT invoice_line_po_or_category CHECK (po_line_id IS NOT NULL OR category IS NOT NULL);
ALTER TABLE credit_note ALTER COLUMN purchase_order_id DROP NOT NULL;
