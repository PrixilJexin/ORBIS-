# ORBIS Database Design (Phase 0 proposal)

PostgreSQL 16, Flyway migrations `V001__...` onward. Conventions:
- PK `id UUID` (generated app-side, UUIDv7-style ordering where available).
- Every tenant-owned table has `tenant_id UUID NOT NULL REFERENCES organization(id)` and an index starting with `tenant_id`.
- Money: `NUMERIC(19,4)`; rates `NUMERIC(7,4)`; quantities `NUMERIC(19,4)`. Java `BigDecimal` only. Currency `CHAR(3)`.
- Timestamps `TIMESTAMPTZ` stored in UTC; `created_at`, `updated_at`, `version BIGINT` (optimistic lock) on mutable aggregates.
- Business uniqueness is per tenant: `UNIQUE (tenant_id, <business key>)`.
- Soft deletion (`archived_at`) for suppliers/products; hard delete blocked by FKs when history exists.

## Entity overview

```mermaid
erDiagram
  ORGANIZATION ||--o{ APP_USER : employs
  APP_USER ||--o{ USER_ROLE : has
  ORGANIZATION ||--o{ SUPPLIER : owns
  ORGANIZATION ||--o{ PRODUCT : owns
  ORGANIZATION ||--o{ WAREHOUSE : owns
  SUPPLIER ||--o{ PURCHASE_ORDER : receives
  PURCHASE_REQUISITION ||--|{ REQUISITION_LINE : contains
  PURCHASE_REQUISITION ||--o| PURCHASE_ORDER : converts_to
  PURCHASE_ORDER ||--|{ PO_LINE : contains
  PO_LINE }o--|| PRODUCT : of
  PURCHASE_ORDER ||--o{ GOODS_RECEIPT : fulfilled_by
  GOODS_RECEIPT ||--|{ GOODS_RECEIPT_LINE : contains
  GOODS_RECEIPT_LINE ||--o| STOCK_MOVEMENT : creates
  WAREHOUSE ||--o{ STOCK_LEVEL : holds
  PRODUCT ||--o{ STOCK_LEVEL : tracked_in
  STOCK_LEVEL ||--o{ STOCK_MOVEMENT : changed_by
  SUPPLIER ||--o{ INVOICE : bills
  INVOICE ||--|{ INVOICE_LINE : contains
  INVOICE ||--o{ MATCH_RESULT : evaluated_by
  MATCH_RESULT ||--o{ MATCH_EXCEPTION : raises
  WORKFLOW_DEFINITION ||--|{ WORKFLOW_STEP_DEF : has
  WORKFLOW_INSTANCE ||--|{ APPROVAL_TASK : has
  ORGANIZATION ||--o{ AUDIT_LOG : records
  APP_USER ||--o{ NOTIFICATION : receives
  ORGANIZATION ||--o{ WEBHOOK_ENDPOINT : registers
  WEBHOOK_ENDPOINT ||--o{ WEBHOOK_DELIVERY : attempts
  ORGANIZATION ||--o{ API_KEY : issues
```

## Table groups

| Group | Tables |
|---|---|
| Identity | `organization`, `app_user`, `user_role`, `refresh_token` (hashed, family id, rotated/revoked), `invitation` |
| Master data | `supplier`, `product`, `product_category`, `warehouse`, `org_setting` (matching tolerances, negative-stock rule, SoD policy) |
| Procurement | `purchase_requisition`, `requisition_line`, `requisition_comment`, `purchase_order`, `po_line`, `document_sequence` |
| Inventory | `stock_level` (unique tenant+warehouse+product, `version`), `stock_movement` (append-only, signed qty, type, reference) |
| Receiving | `goods_receipt` (unique tenant+idempotency/delivery ref), `goods_receipt_line` (received/damaged/rejected) |
| Invoicing | `invoice` (unique tenant+supplier+invoice_number), `invoice_line`, `match_result`, `match_exception`, `payment` |
| Workflow | `workflow_definition`, `workflow_step_def`, `workflow_instance`, `approval_task`, `delegation` |
| Platform | `audit_log` (INSERT/SELECT only grant; trigger rejects UPDATE/DELETE), `notification`, `attachment` (S3 key, SHA-256, content type), `webhook_endpoint`, `webhook_delivery`, `api_key` (hash only), `integration_log`. (A generic idempotency-key table is intentionally not implemented; duplicates are prevented by unique business keys.) |

## Integrity decisions
- **Numbering**: `document_sequence(tenant_id, doc_type, year, next_value)` updated with `UPDATE ... RETURNING` inside the creating transaction → gap-tolerant, race-free, unique per tenant.
- **Stock**: `stock_level.quantity` is changed only via `StockService`, which takes a pessimistic row lock (`SELECT ... FOR UPDATE`), applies a `CHECK (quantity >= 0 OR allow_negative)` rule in code and always inserts a `stock_movement`. Movements are append-only.
- **Duplicate receipt/invoice**: unique constraints are the final arbiter; services translate violations to 409.
- **Audit immutability**: DB trigger blocks UPDATE/DELETE; application role has no DELETE grant.
- **Cross-tenant FK safety**: composite FKs `(tenant_id, id)` on key relations (e.g. `po_line → product`) so a row can never reference another tenant's record even by SQL bug.

## Invoices and attachments (V005)
- `invoice` / `invoice_line` / `invoice_exception`: every invoice line references a `po_line`; a partial unique index `(tenant, supplier, lower(supplier_invoice_number)) WHERE status <> CANCELLED` blocks duplicate supplier invoices while letting a cancelled one free its number. `invoice_line (invoice_id, line_no)` is DEFERRABLE so lines can be replaced in one transaction.
- **Three-way matching** compares per line: ordered vs accepted-received (goods receipts) vs invoiced. Only invoices in PENDING_APPROVAL / APPROVED / PAID claim received quantity; drafts reserve nothing. Matching locks the purchase-order row, so two invoices cannot claim the same goods concurrently.
- Exception codes: NO_RECEIPT, QUANTITY_EXCEEDS_RECEIVED, PRICE_VARIANCE (organization `price_tolerance_percent`, default 2.00), TAX_RATE_MISMATCH, TOTAL_MISMATCH. Overrides need INVOICE_OVERRIDE and a written reason, survive re-matching, and are cleared when the invoice is edited.
- `attachment`: metadata only (name, detected content type, size, SHA-256, server-generated `storage_key` = `<tenant>/<uuid>`); bytes live in S3. Ownership is resolved through the `AttachmentTarget` interface implemented by each owning module.
