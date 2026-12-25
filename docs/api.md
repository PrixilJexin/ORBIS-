# ORBIS API

Base path `/api/v1`. JSON. OpenAPI served by SpringDoc at `/v3/api-docs` (Swagger UI in dev only).

**Envelope**: success returns the resource or `{ "items": [], "page": 0, "size": 20, "totalElements": 0, "totalPages": 0 }`. Errors (RFC 7807 style):
```json
{ "type": "orbis/validation", "title": "Validation failed", "status": 400,
  "code": "VALIDATION_ERROR", "correlationId": "…", "errors": [{"field":"email","message":"must be valid"}] }
```
Paging/sort/filter via `page,size,sort=field,dir&q=…&status=…`.

**Decimals** (amounts, quantities, prices, tax rates, percentages) are JSON strings with exact digits, e.g. `"grandTotal": "59.50"`, in responses, webhooks and the public API; requests accept strings or numbers. Counts are plain numbers.

**Idempotency-Key.** Any signed-in `POST`, `PUT`, `PATCH` or `DELETE` under `/api/v1` (except `/auth/*`) may carry `Idempotency-Key: <1–255 visible ASCII characters>`, for example a UUID per user action. The first response is kept for 24 hours; a retry with the same key and the same request returns that response again with `Idempotent-Replayed: true`, and the action does not run twice. The same key with a different method, path, query or body answers **422** `IDEMPOTENCY_KEY_REUSED`; a retry while the first request is still running answers **409** `IDEMPOTENCY_REQUEST_IN_PROGRESS` (retry shortly). Keys are per user. 401, 403, 429 and 5xx answers are not kept, so those requests can be retried with the same key. Multipart uploads are matched on method, path, query, media type and length. The web app sends a fresh key with every change and repeats a request once with the same key when the connection drops.

Business keys also prevent duplicates regardless of the header: unique delivery note per goods receipt, unique supplier invoice and credit note numbers per supplier, unique document numbers, and row locks on the purchase order while receiving or matching (a repeat answers **409**).

| Area | Endpoints (summary) |
|---|---|
| Auth (`X-Requested-With` header required on refresh and logout) | `POST /auth/register`, `/auth/login` (answers `{mfaRequired, challenge}` instead of a session when two-step sign-in is on), `POST /auth/login/mfa` (`{challenge, code}`; authenticator or recovery code), `/auth/refresh`, `/auth/logout`, `GET /auth/me`, `POST /auth/accept-invitation` |
| Account | `POST /auth/forgot-password` (always 202), `POST /auth/reset-password` (`{token, password}`), `POST /auth/verify-email`, `POST /auth/resend-verification`, `POST /auth/change-password`, `PUT /auth/me/preferences` (`{emailNotifications}`) |
| Two-step sign-in | `POST /auth/mfa/setup` (secret + otpauth URI), `POST /auth/mfa/enable` (`{code}` → 10 recovery codes, shown once), `POST /auth/mfa/disable` (`{password, code}`), `POST /auth/mfa/recovery-codes` (new set), `GET /auth/mfa` (codes left). Organizations can require it (`requireMfa` in `PUT /organization`); until a user enrols every non-auth call answers 403 `MFA_SETUP_REQUIRED` |
| Signed-in devices | `GET /auth/sessions` (browser, address, sign-in and last-use times, `current`), `DELETE /auth/sessions/{id}` (signs that device out at once; for the current one the refresh cookie is cleared too), `POST /auth/sessions/revoke-others` (`{revoked}`). Changing the password keeps this device and signs out all others; a password reset or disabling a user signs out everywhere |
| Data export (owners, `DATA_EXPORT`) | `GET /organization/export?documents=true\|false`: a ZIP of the whole organization, see below; 3 per minute |
| Payment runs (`INVOICE_PAY`) | `GET /payment-runs/payable` (approved invoices, net of credit notes, with supplier IBAN and the run they are in), `POST /payment-runs` `{executionDate, invoiceIds}`, `GET /payment-runs`, `GET /payment-runs/{id}`, `POST /{id}/confirm\|cancel`, `GET /{id}/sepa.xml` (pain.001.001.09, EUR only), `GET /{id}/payments.csv`; organization account `PUT /organization/bank-account` `{iban, bic}` (`ORG_MANAGE`). See below |
| Budgets | `GET /budgets?year=` (`BUDGET_MANAGE` or `ANALYTICS_READ`: amount, committed, spent, in approval, remaining, used %), `PUT /budgets` `{department, year, amount}` (create or update, `BUDGET_MANAGE`), `DELETE /budgets/{id}`, `GET /budgets/check?department=&date=&amount=` (for forms). Orders take an optional `department` (copied from the requisition), invoices without an order too; organization setting `budgetBlocking` |
| Exchange rates | `GET /exchange-rates`, `PUT /exchange-rates` `{currency, rateDate, rate}` (1 unit = rate units of the base currency; one rate per currency and day, replaced when set again), `DELETE /exchange-rates/{id}`, `POST /exchange-rates/import-ecb` (EUR organizations; fetches the ECB daily reference rates). Orders take an optional `currency` |
| Deletion and erasure (owners) | `POST /organization/deletion` `{password, confirmName}` → 202 `{purgeAfter}` (`ORG_DELETE`); `POST /users/{id}/erase` (`USER_ERASE`, only a disabled user who is not you); platform `POST /platform/organizations/{id}/restore`. See below |
| Organization | `GET/PUT /organization`, `GET/PUT /organization/settings`, `POST /organization/invitations`, `GET /users`, `PUT /users/{id}/roles`, `PUT /users/{id}/status` |
| Platform admin | `GET /platform/organizations`, `POST /platform/organizations/{id}/suspend|activate`, `GET /platform/metrics` |
| Suppliers | CRUD `/suppliers`, `POST /{id}/archive`, `GET /suppliers/{id}/purchase-history`, `POST /suppliers/import?dryRun=true\|false` (multipart CSV), `GET /suppliers/import-template.csv` |
| Requisitions | CRUD `/requisitions`, `POST /{id}/submit|approve|reject|cancel|convert`, `GET/POST /{id}/comments`, `/{id}/history`, `/{id}/documents` |
| Purchase orders | CRUD `/purchase-orders`, `POST /{id}/submit|approve|send|cancel|close`, `GET /{id}/pdf`, `/{id}/history` |
| Catalogue/Inventory | `/products`, `POST /products/import?dryRun=` (multipart CSV), `GET /products/import-template.csv`, `/warehouses`, `/inventory/stock`, `/inventory/movements`, `POST /inventory/{adjust|transfer|reserve|release|consume}`, `GET /inventory/dashboard` |
| Goods receipts | `POST /goods-receipts` (partial deliveries, damaged/rejected, duplicate delivery note -> 409), `GET /goods-receipts`, `GET /{id}`, `GET /expected/{purchaseOrderId}` |
| Invoices | `POST/GET /invoices`, `GET|PUT /invoices/{id}`, `POST /{id}/submit` (runs three-way matching), `GET /{id}/match` (live PO x receipt x invoice comparison), `POST /{id}/exceptions/{exceptionId}/override` (finance, reason required), `POST /{id}/approve|reject|pay|cancel`, `GET /{id}/history`; `GET /invoices?supplierId=` is the supplier invoice history. Invoice views carry `creditedTotal` and `netPayable`. **Without a purchase order**: leave out `purchaseOrderId`, give `supplierId` (active supplier), optionally `currency` (default: the organization's), and on every line `category` and `description` without `poLineId`; such an invoice gets no three-way match (only the stated-total check) and always goes through approval. `GET /analytics/finance` reports `nonPoSpendByCategory` |
| Credit notes | `POST/GET /credit-notes` (`?status=&supplierId=&invoiceId=&q=`), `GET\|PUT /credit-notes/{id}`, `POST /{id}/submit\|approve\|reject\|settle\|cancel`, `GET /{id}/history`; `GET /invoices/{id}/credit-notes`, `GET /invoices/{id}/creditable` |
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

## Credit notes
A supplier credit note corrects an **approved or paid** invoice (an approved invoice cannot be cancelled). Each line names an invoice line (`invoiceLineId`, `quantity`, `unitPrice`) and always takes that line's tax rate. A returned item is credited at the invoiced price; a price correction credits the full quantity at the price difference.

- Quantity per line cannot exceed the invoiced quantity, and the unit price cannot exceed the invoiced price (422 `QUANTITY_EXCEEDS_INVOICE` / `PRICE_EXCEEDS_INVOICE`).
- The net amount credited per invoice line, over all credit notes in approval, approved or settled, can never exceed the line's net amount (422 `CREDIT_EXCEEDS_INVOICE`). Submissions lock the invoice row, so two notes submitted at once cannot both use the same amount. `GET /invoices/{id}/creditable` shows what is left.
- The supplier's credit note number is unique per supplier unless cancelled (409 `DUPLICATE_CREDIT_NOTE`).
- Lifecycle `DRAFT → PENDING_APPROVAL → APPROVED → SETTLED`, or `CANCELLED` from draft or approval. Approval is one step by `INVOICE_OVERRIDE` (finance manager or owner); with segregation of duties not by the person who entered it. Rejecting needs a comment and returns the note to draft. `settle` (`INVOICE_PAY`, `{settlementReference, settledAt}`) records the refund or the offset against a payment.
- Approved and settled credit notes reduce the invoice's `netPayable` and the analytics figures `payablesOutstanding`, `payablesOverdue` and `payablesAging`. They do not change three-way-matching quantities.

## Organization export
`GET /organization/export` streams `orbis-export-<org>-<date>.zip`:

- `data/<table>.json`: one JSON array per table, column names as in the database, read in a single repeatable-read transaction so all files show the same moment. Users carry their `roles`.
- `documents/<attachment id>/<file name>`: the uploaded files (unless `documents=false`); `data/attachment.json` holds owner and SHA-256 for each.
- `manifest.json`: organization, time, exporting user, row count per table, documents included, and any document that could not be read from storage.

Never included: password hashes, two-step sign-in secrets, API key hashes, webhook secrets, invitation tokens, and the session, token, recovery-code and idempotency tables. Every export is audited (`ORGANIZATION_EXPORTED`). A test fails when a new table holding tenant data is neither exported nor explicitly excluded.

## Multiple currencies
- Orders (optional `currency`) and invoices without an order keep their own currency; invoices against an order use the order's.
- Analytics, budgets and approval bands convert to the organization's currency with the latest rate on or before the document date (payments: the payment date; approval bands: today). A document without a known rate is never guessed at: analytics and budgets leave it out and report `unconvertedDocuments` / `unconverted`, approval uses the strictest band, and a blocking budget check refuses it (422 `NO_EXCHANGE_RATE`).
- `GET /analytics/overview` reports `baseCurrency`.

## Budgets
- One budget per department (case and surrounding spaces ignored) and calendar year, in the organization's currency; documents in another currency are not counted or checked yet.
- **Committed** = approved, sent or receiving orders of the department and year (by order date), minus their approved and paid invoices. **Spent** = approved and paid invoices of the year (by invoice date) whose order, or which itself without an order, belongs to the department, minus approved and settled credit notes.
- Submitting a requisition (estimated total), an order or an invoice without an order is checked against what remains. By default an excess is allowed, audited (`BUDGET_EXCEEDED`), noted in the document's history and sent to finance managers; with `budgetBlocking` it is refused with 422 `OVER_BUDGET`. Departments without a budget are not checked.

## Payment runs
- Suppliers and the organization carry an `iban` (validated by length per country and the ISO 13616 mod-97 check: 422 `INVALID_IBAN`) and an optional `bic` (422 `INVALID_BIC`).
- **Create**: every invoice must be approved (409 `NOT_PAYABLE`), still owe something after approved credit notes (422 `NOTHING_TO_PAY`), share one currency (422 `MIXED_CURRENCIES`), not be in another run that is not cancelled (409 `INVOICE_IN_OTHER_RUN`), and have a supplier with an IBAN (422 `SUPPLIER_IBAN_MISSING`); the organization needs its own IBAN (422 `ORG_BANK_ACCOUNT_MISSING`); the execution date is today up to one year ahead. Payee names, accounts and amounts are frozen in the run.
- **Bank file**: `sepa.xml` is a pain.001.001.09 credit transfer initiation (validated against the ISO 20022 schema in the tests), message id = run number, end-to-end id = invoice number, remittance "Invoice <supplier number> / <our number>", text reduced to the SEPA character set. Non-euro runs get the CSV only (422 `SEPA_REQUIRES_EUR`). Downloads are audited.
- **Confirm** after the bank accepted the file: all invoices become `PAID` on the execution date with the run number as payment reference. With segregation of duties another person must confirm (403 `SEGREGATION_OF_DUTIES`). If an invoice changed since (paid by hand, new credit note) the run must be cancelled and recreated (409 `RUN_OUT_OF_DATE`). **Cancel** (drafts only, 409 `NOT_DRAFT` otherwise) frees the invoices.

## Deleting an organization and erasing a person
- **Deleting** needs the owner's password (403 `WRONG_PASSWORD`) and the organization's name, case and surrounding spaces ignored (422 `NAME_MISMATCH`). The organization becomes `DELETION_PENDING` at once: every member is signed out, sign-in answers 403 `ORG_DELETED`, API keys, webhooks and escalations stop. After the grace period (`orbis.deletion.grace`, default 30 days) a scheduled job deletes every row of the tenant, its audit log included, and its stored documents; a platform audit entry `ORGANIZATION_PURGED` without personal data remains. Until then the platform operator can `restore` it (409 `NOT_PENDING_DELETION` otherwise); suspend/activate answer 409 `DELETION_PENDING`.
- **Erasing a person** (GDPR art. 17) keeps the business records they created or approved, but replaces their name with "Former user …" and their e-mail with an unusable address, removes their notifications, tokens, recovery codes and sessions, and replaces their name and e-mail inside audit values with `[erased]`. It cannot be undone, the account cannot be re-enabled (422 `USER_ERASED`), and it is audited as `USER_ERASED`. Refusals: `SELF_ERASURE`, `USER_NOT_DISABLED`, 409 `ALREADY_ERASED`.
- The audit log and stock movements stay append-only: the database allows a delete or an audit-value rewrite only inside a transaction that declared the purge or erasure of that one tenant.

## CSV import
`POST /suppliers/import` and `POST /products/import` take a multipart `file` (UTF-8 CSV, comma or semicolon separated, optional BOM, at most 2 MB and 5,000 rows). Column headers are the field names of the single-record request (`code`, `legalName`, … / `sku`, `name`, `unit`, …; case, spaces and underscores are ignored); the template endpoints return the header line.

- `dryRun=true` (default) validates every row with the same rules as the single-record endpoint and also reports duplicate keys inside the file. Nothing is written.
- `dryRun=false` repeats the validation and, only if every row is valid, creates all rows in **one transaction**. A conflict with existing data (for example a code that already exists) rolls back the whole file.

The answer is `{dryRun, rows, imported, errors: [{row, field, message}]}`; `row` is the spreadsheet row (the header is row 1). Both modes need the write permission of the module (`SUPPLIER_WRITE` / `PRODUCT_WRITE`).
