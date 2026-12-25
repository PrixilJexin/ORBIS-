# ORBIS API

Base path `/api/v1`. JSON. OpenAPI served by SpringDoc at `/v3/api-docs` (Swagger UI in dev only).

**Envelope**: success returns the resource or `{ "items": [], "page": 0, "size": 20, "totalElements": 0, "totalPages": 0 }`. Errors (RFC 7807 style):
```json
{ "type": "orbis/validation", "title": "Validation failed", "status": 400,
  "code": "VALIDATION_ERROR", "correlationId": "…", "errors": [{"field":"email","message":"must be valid"}] }
```
Paging/sort/filter via `page,size,sort=field,dir&q=…&status=…`.

There is no generic `Idempotency-Key` mechanism. Duplicate submissions are prevented by business keys instead: unique delivery note per goods receipt, unique supplier invoice number per supplier, unique document numbers, and row locks on the purchase order while receiving or matching (a repeat answers **409**).

| Area | Endpoints (summary) |
|---|---|
| Auth (`X-Requested-With` header required on refresh and logout) | `POST /auth/register`, `/auth/login` (answers `{mfaRequired, challenge}` instead of a session when two-step sign-in is on), `POST /auth/login/mfa` (`{challenge, code}`; authenticator or recovery code), `/auth/refresh`, `/auth/logout`, `GET /auth/me`, `POST /auth/accept-invitation` |
| Account | `POST /auth/forgot-password` (always 202), `POST /auth/reset-password` (`{token, password}`), `POST /auth/verify-email`, `POST /auth/resend-verification`, `POST /auth/change-password`, `PUT /auth/me/preferences` (`{emailNotifications}`) |
| Two-step sign-in | `POST /auth/mfa/setup` (secret + otpauth URI), `POST /auth/mfa/enable` (`{code}` → 10 recovery codes, shown once), `POST /auth/mfa/disable` (`{password, code}`), `POST /auth/mfa/recovery-codes` (new set), `GET /auth/mfa` (codes left). Organizations can require it (`requireMfa` in `PUT /organization`); until a user enrols every non-auth call answers 403 `MFA_SETUP_REQUIRED` |
| Organization | `GET/PUT /organization`, `GET/PUT /organization/settings`, `POST /organization/invitations`, `GET /users`, `PUT /users/{id}/roles`, `PUT /users/{id}/status` |
| Platform admin | `GET /platform/organizations`, `POST /platform/organizations/{id}/suspend|activate`, `GET /platform/metrics` |
| Suppliers | CRUD `/suppliers`, `POST /{id}/archive`, `GET /suppliers/{id}/purchase-history`, `POST /suppliers/import?dryRun=true\|false` (multipart CSV), `GET /suppliers/import-template.csv` |
| Requisitions | CRUD `/requisitions`, `POST /{id}/submit|approve|reject|cancel|convert`, `GET/POST /{id}/comments`, `/{id}/history`, `/{id}/documents` |
| Purchase orders | CRUD `/purchase-orders`, `POST /{id}/submit|approve|send|cancel|close`, `GET /{id}/pdf`, `/{id}/history` |
| Catalogue/Inventory | `/products`, `POST /products/import?dryRun=` (multipart CSV), `GET /products/import-template.csv`, `/warehouses`, `/inventory/stock`, `/inventory/movements`, `POST /inventory/{adjust|transfer|reserve|release|consume}`, `GET /inventory/dashboard` |
| Goods receipts | `POST /goods-receipts` (partial deliveries, damaged/rejected, duplicate delivery note -> 409), `GET /goods-receipts`, `GET /{id}`, `GET /expected/{purchaseOrderId}` |
| Invoices | `POST/GET /invoices`, `GET|PUT /invoices/{id}`, `POST /{id}/submit` (runs three-way matching), `GET /{id}/match` (live PO x receipt x invoice comparison), `POST /{id}/exceptions/{exceptionId}/override` (finance, reason required), `POST /{id}/approve|reject|pay|cancel`, `GET /{id}/history`; `GET /invoices?supplierId=` is the supplier invoice history |
| Attachments | `POST /attachments` (multipart: ownerType = INVOICE / GOODS_RECEIPT / REQUISITION, ownerId, file), `GET /attachments?ownerType=&ownerId=`, `GET /attachments/{id}/download`, `DELETE /attachments/{id}`. PDF, PNG, JPEG up to 10 MB, type detected from file content |
| Workflow | `GET/PUT /workflow/definitions`, `GET /approvals/inbox`, `POST /approvals/{taskId}/approve|reject|request-info|delegate` |
| Notifications | `GET /notifications`, `GET /notifications/unread-count`, `POST /{id}/read`, `POST /read-all` |
| Analytics | `GET /analytics/{overview|procurement|inventory|finance}?from=&to=`, `GET /analytics/export/{report}.csv` |
| Audit | `GET /audit-logs?entityType=&entityId=&userId=&action=&from=&to=&page=&size=` (ISO date-times, size up to 100) |
| Integrations (owner only) | `GET/POST /integrations/api-keys`, `DELETE /integrations/api-keys/{id}` (revoke), `GET /integrations/api-scopes`; `GET/POST /integrations/webhooks`, `PUT/DELETE /webhooks/{id}`, `POST /webhooks/{id}/rotate-secret|test`, `GET /webhooks/{id}/deliveries`, `POST /integrations/deliveries/{id}/retry`, `GET /integrations/webhook-events`; `GET /integrations/logs?source=&success=`; `POST /integrations/sap/preview/{purchase-orders|suppliers|inventory}` (simulation, transmits nothing) |
| Public API (API key, read-only) | `GET /public/purchase-orders`, `/public/purchase-orders/{id}`, `/public/suppliers`, `/public/inventory/stock`, `/public/invoices` with header `X-API-Key: orbis_<prefix>_<secret>`; scopes `PURCHASE_ORDERS_READ`, `SUPPLIERS_READ`, `INVENTORY_READ`, `INVOICES_READ`; 120 requests/minute/key |

Status codes: 400 validation, 401 unauthenticated, 403 lacking permission, 404 not found *or other tenant*, 409 conflict (duplicate, invalid state transition, optimistic lock), 422 business-rule violation (e.g. negative stock), 429 rate limit.

## Webhooks
Events are the audit actions listed by `GET /integrations/webhook-events` plus `webhook.test`. Each delivery is a `POST` of JSON `{ id, event, createdAt, entity: { type, id }, data }` with headers `X-Orbis-Event`, `X-Orbis-Delivery`, `X-Orbis-Timestamp` and `X-Orbis-Signature: sha256=<hex HMAC-SHA256(secret, timestamp + "." + rawBody)>`. Any 2xx response is success. Failures are retried after 30 s, 60 s, 2 min … (doubling, capped at 1 h) up to 6 attempts, then marked FAILED and can be retried by hand. Receivers should verify the signature, reject timestamps older than a few minutes, and de-duplicate on `X-Orbis-Delivery` (delivery is at-least-once).

OpenAPI is served at `/v3/api-docs` (Swagger UI at `/swagger-ui.html` in the `dev` profile only).

## CSV import
`POST /suppliers/import` and `POST /products/import` take a multipart `file` (UTF-8 CSV, comma or semicolon separated, optional BOM, at most 2 MB and 5,000 rows). Column headers are the field names of the single-record request (`code`, `legalName`, … / `sku`, `name`, `unit`, …; case, spaces and underscores are ignored); the template endpoints return the header line.

- `dryRun=true` (default) validates every row with the same rules as the single-record endpoint and also reports duplicate keys inside the file. Nothing is written.
- `dryRun=false` repeats the validation and, only if every row is valid, creates all rows in **one transaction**. A conflict with existing data (for example a code that already exists) rolls back the whole file.

The answer is `{dryRun, rows, imported, errors: [{row, field, message}]}`; `row` is the spreadsheet row (the header is row 1). Both modes need the write permission of the module (`SUPPLIER_WRITE` / `PRODUCT_WRITE`).
