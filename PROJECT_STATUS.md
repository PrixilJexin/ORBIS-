# ORBIS — Project Status

Last updated: 2026-12-25 (Phase 11: production-readiness hardening)

## Completed
- **Phase 0** (documents only, nothing executed yet): architecture, database design, API design, security model, 6 ADRs, folder skeleton, `.gitignore`, `.env.example`, README skeleton, LICENSE. `git init` done.

- **Phase 1** (foundation) — verified:
  - backend: Spring Boot 3.5.0 / Java 21, Flyway V001 (organization, app_user, user_role, refresh_token, append-only audit_log), global error envelope, correlation-id filter, stateless security with JSON 401/403, CORS, security headers. `mvn verify`: 4 Testcontainers tests pass (health public, 401 envelope, headers, audit_log immutability).
  - frontend: Vite/React 19/TS strict/Tailwind 4, router + TanStack Query, typed api client. typecheck, 2 Vitest tests and production build pass.
  - infra: Dockerfiles + docker-compose (postgres, redis, s3mock, backend, frontend). `docker compose up --build` -> all services healthy; /actuator/health UP directly and through nginx; /api without token -> 401.

- **Phase 2** (identity, organization, tenancy) — verified:
  - Registration (creates org + owner), login, refresh-token rotation with reuse detection (family revocation, audited), logout, /auth/me; HttpOnly SameSite=Strict cookie scoped to /api/v1/auth; X-Requested-With guard on cookie endpoints; BCrypt(12); in-memory rate limiter on unauthenticated auth endpoints.
  - JWT filter re-reads user + organization each request, so disabling a user, changing roles or suspending an org takes effect immediately.
  - Explicit permissions (RolePermissions) enforced with @PreAuthorize on services; TenantContext derives tenant only from the principal (runAs for background jobs).
  - Organization profile/settings, invitations (token returned once, only hash stored, 7-day expiry), user list/roles/status (last-owner protection), platform admin suspend/activate (no tenant data access). All sensitive changes audited without secrets.
  - Flyway V002 (invitation). `mvn verify`: **25 tests pass** (Foundation 4, Identity 15, TenantIsolation 5, RateLimiter 1) incl. cross-tenant 404s, spoofed tenant header/param ignored, platform-admin boundaries, tampered JWT, refresh replay, disabled user, suspended org.
  - Docker smoke test: register -> login -> authenticated GET /organization -> 401 without token, through nginx.

- **Phase 3** (suppliers, procurement, workflow) — verified:
  - Suppliers: CRUD, auto/explicit code, search/filter/sort/paging (whitelisted sort), status management, archive (blocked while open orders exist), delete only without history, purchase-history endpoint, audit without bank data.
  - Requisitions: draft/edit/submit/cancel, comments, status history, owner-only visibility for employees, approve/reject/request-info shortcuts, conversion to PO (once).
  - Purchase orders: server-computed half-up totals (client totals rejected), transition map with 409 on invalid moves, submit/approve/send/cancel/close, PDF export (OpenPDF), per-tenant gap-free numbering (12-way concurrent test), composite tenant FKs.
  - Workflow engine: configurable amount bands (defaults 1,000 / 10,000 per spec), sequential steps, inbox, delegation, reject with mandatory reason, request-info, segregation of duties (no self-approval, no approving two steps; per-org switch), outcomes applied atomically via synchronous events.
  - Architecture: TenantOwnedEntity/TenantRepository + ArchitectureTest (scoped queries, repository privacy, module dependencies; includes a test proving rules can fail).
  - Flyway V003. `mvn verify`: **60 tests pass** (Architecture 9, Foundation 4, Identity 15, ProcurementFlow 7, ProcurementTenantIsolation 2, RateLimiter 1, Supplier 7, TenantIsolation 5, Workflow 10).
  - Not re-run in Docker this phase (compose smoke test was Phase 2).

### Deferred from Phase 3 (explicitly not done)
- Requisition supporting-document attachments: needs S3 storage (Phase 5).
- Approval escalation job, deadline-driven escalation and notifications: due dates are stored and shown (overdue flag in inbox) but nothing escalates or notifies yet (Notification module pending).
- Supplier invoice history and performance metrics: need invoices/receipts (Phases 4-5). Purchase history is done.
- Goods-receipt association on POs and PARTIALLY/FULLY_RECEIVED transitions: Phase 4 (statuses and transitions already modelled).
- A workflow with an approver role nobody holds stalls until the owner reconfigures or the requester cancels; no automatic detection yet.

## Historical note (written in Phase 3)
Phases 4-10. Redis is wired but unused. Known gaps carried forward: no email delivery yet (invitation token is returned to the inviter); rate limiter is in-memory (Redis-backed planned for Phase 9); no frontend auth pages yet (Phase 8).

## Environment findings (blockers for Phase 1)
| Need | Found | Action |
|---|---|---|
| JDK 21 / Maven 3.9.9 | portable in `.tools/` (git-ignored) | Use: `export JAVA_HOME=$PWD/.tools/jdk-21.0.13.1+2 PATH=$JAVA_HOME/bin:$PWD/.tools/apache-maven-3.9.9/bin:$PATH` |
| Node 20+ | v22.21.1 OK | — |
| Docker 29 | running | Testcontainers needs >=1.21.3 and -Dapi.version=1.44 (set in pom). MinIO images unavailable -> adobe/s3mock locally |
| PostgreSQL/Redis | none local | Provided by Docker Compose / Testcontainers |


## Phase 4 — Inventory, warehouse and goods receiving: COMPLETE
`mvn verify`: **83 tests, 0 failures** (ArchitectureTest 12, FoundationTest 4, GoodsReceiptTest 10, IdentityTest 15, InventoryTest 10, ProcurementFlowTest 7, ProcurementTenantIsolationTest 2, RateLimiterTest 1, SupplierTest 7, TenantIsolationTest 5, WorkflowTest 10). Not re-run in Docker this phase.

Delivered: V004 migration (product, warehouse, stock_level, append-only stock_movement, goods_receipt(+lines)); product/warehouse CRUD; stock adjust/transfer/reserve/release/consume (row-locked, ledgered); inventory dashboard; goods receipts (partial, damaged/rejected, duplicate delivery-note prevention, over-receipt blocked, PO status updates, unit-cost update); `allowNegativeStock` org setting.

Bugs found by the new tests and fixed: `Map.of().get(null)` NPE in WarehouseService when no manager; audit `entity_id` (VARCHAR 64) overflowed by a `product@warehouse` id on stock adjustment.

Tests cover: concurrent consumption (20 parallel vs 10 units -> exactly 10 succeed), opposing concurrent transfers (no deadlock, stock conserved), concurrent identical deliveries (exactly one), concurrent distinct deliveries (cannot exceed ordered qty), atomic rollback, append-only trigger, permissions, cross-tenant 404s. ArchitectureTest extended to inventory/receiving.

### Phase 4 deferred / limitations
- Delivery-document attachments on receipts need S3 (Phase 5).
- Receiving allowed only for POs in SENT / PARTIALLY_RECEIVED. Valuation = last purchase price.
- Reorder alert notifications not implemented (dashboard exposes low/out-of-stock data); notifications come in Phase 6.

## Phase 5 — Invoices, S3 attachments, three-way matching: COMPLETE
`mvn verify`: **103 tests, 0 failures** (new: InvoiceTest 12, AttachmentTest 5; ArchitectureTest now 15). Docker smoke test (fresh DB with V005, S3Mock, upload and download through nginx, bytes identical): passed.

Delivered: V005 (invoice, invoice_line, invoice_exception, attachment, price tolerance org setting, INVOICE workflow type); invoice lifecycle DRAFT -> MATCH_EXCEPTION / PENDING_APPROVAL -> APPROVED -> PAID (or CANCELLED); three-way matching with exceptions and finance overrides (segregation of duties enforced); invoice approval workflow (default: finance below 5,000; finance + owner from 5,000); S3 storage module with content-sniffed PDF/PNG/JPEG, sanitized names, server-generated keys, no-store/nosniff downloads; attachments for invoices, goods receipts (delivery documents) and requisitions (supporting documents). New permissions: INVOICE_READ (PM, DM, FM), INVOICE_WRITE (PM, FM), INVOICE_OVERRIDE and INVOICE_PAY (FM); owner has all.

Bugs found and fixed this phase:
- Hibernate schema validation caught CHAR vs VARCHAR on attachment.sha256.
- Replacing invoice lines violated the unique line number (constraint is now deferrable).
- Draft invoices wrongly reserved received quantity (now only invoices in approval, approved or paid claim it).
- Malformed UUID/enum request parameters returned 500 (now 400; 405 and 415 handlers added).
- Stale local .env still pointed S3_ENDPOINT at the old minio host (fixed locally; .env.example was already correct). Found only by the Docker smoke test.
- The multipart limit equalled the service limit, so oversize uploads dropped the connection (multipart guard is now coarser than the 10 MB service limit).

### Phase 5 deferred / limitations
- Only PO-backed invoices (every line references a PO line); non-PO and credit-note invoices are not supported. An approved invoice cannot be cancelled.
- Payment is recorded (reference and date) but there is no bank or payment integration.
- Approval escalation job and notifications still deferred (Phase 6). A workflow stalls if an approver role is held by nobody.
- Supplier performance metrics (on-time delivery, price variance history) are deferred to Phase 6 analytics; invoice history per supplier is `GET /invoices?supplierId=`.
- No virus scanning of uploads (type sniffing and size limits only). Orphaned S3 objects are possible if the object removal after a delete fails (logged).

## Phase 6 — Notifications, escalation, audit API, analytics: COMPLETE
- In-app notifications (`/api/v1/notifications`): approval requests, decisions, escalations, match exceptions, low/out-of-stock alerts. **E-mail delivery is NOT implemented** (documented limitation; the producer API is the single place to add it).
- Approval escalation job (atomic claim, notifies owner + submitter, audit entry).
- Audit log query API with filters (`AUDIT_READ`).
- Analytics (overview, procurement, inventory, finance) and CSV exports with formula-injection guard.
- Tests: NotificationTest (6), AnalyticsTest (5).

## Phase 7 — Integrations: COMPLETE
- API keys (hash only, shown once, scopes, expiry, revoke, per-key rate limit) usable only on `/api/v1/public/**`, read-only.
- Webhooks: transactional outbox from audit events, HMAC-SHA256 signatures, encrypted secrets (AES-GCM), SSRF guard (`UrlGuard`), no redirects, exponential backoff (max 6 attempts), manual retry, test event, secret rotation.
- Simulated SAP adapter (ORDERS05 / LFA1 / MARD payload previews). It never transmits anything; it is a simulation, not a real SAP connection.
- Integration log. All of it requires `INTEGRATION_MANAGE` (owner only).
- Tests: IntegrationTest (10). Full backend run: `mvn verify` -> 124 tests, 0 failures.
- Not yet re-verified in the Docker stack (V006/V007).

## Phase 8 — Frontend: COMPLETE
React 19 + TypeScript strict SPA: auth (in-memory access token, single-flight refresh, cookie bootstrap), permission-guarded lazy routes, pages for every module (dashboard, approvals, reports, notifications, audit, suppliers, requisitions, purchase orders, products/stock/warehouses, goods receipts, invoices with match view, settings, integrations, platform). Money and quantities stay strings. `npx tsc -b` clean, Vitest 26 tests pass, production build OK, `npm audit --omit=dev`: 0 vulnerabilities. oxlint reports warnings only.

A real browser run found a UI/API contract mismatch (requisition form omitted required fields); fixed. Reports page: supplier-performance table showed raw field names and UUIDs, chart labels were cut off; fixed in Phase 10.

## Phase 9 — Security review, rate limiting, E2E, CI/CD, Terraform: COMPLETE (with caveats)
- Rate limiting: `RateLimit` interface, in-memory and Redis (Lua sliding window, in-memory fallback) implementations; per IP (auth, refresh), per account (login) and per API key. Client IP resolved through trusted proxies (`forward-headers-strategy: native`). Tests: RedisRateLimiterTest (4, real Redis), ProxyHeadersTest (3).
- Security review written up in `docs/security.md`; `prod` profile emits structured ECS JSON logs.
- Playwright E2E: 4 tests, run against the Docker stack in Chromium.
- Terraform (AWS: VPC, ECS Fargate behind ALB, RDS, ElastiCache, S3, WAF, monitoring): `fmt -check` and `validate` pass. **Never applied.**
- GitHub Actions (ci, codeql, deploy) and Dependabot: valid YAML, **never executed** (no remote).

## Phase 10 — Demo data, documentation, final verification: COMPLETE
- `scripts/seed-demo.mjs` (dev only) drives the real API to create a realistic organization; 8 screenshots in `docs/screenshots/`.
- README, CONTRIBUTING, operations, security, API and database docs brought in line with the as-built system.

### Final verification (2026-12-22)
| Check | Result |
|---|---|
| Backend `mvn verify` | 131 tests, 0 failures, 0 errors |
| Frontend typecheck / Vitest / build | clean / 26 pass / OK |
| Docker stack | healthy (postgres, redis, s3mock, backend, frontend) |
| Playwright E2E (Chromium, against Docker) | 4/4 pass on the final run. One earlier run directly after the screenshot script's logins failed the approval-flow test and passed on three reruns; cause not conclusively identified (likely timing right after a backend restart or per-IP auth limit). |
| `terraform validate` | passes (earlier in this phase; no Terraform file changed since) |

### Not verified / known limitations
- No e-mail delivery (in-app notifications only; invitation token returned to the inviter).
- SAP adapter is a simulation.
- Terraform never applied to AWS; CI/CD workflows never run; prod JSON logging not exercised in a deployed environment.
- No MFA/SSO, no virus scanning of uploads, only PO-backed invoices, payments recorded not executed, no Idempotency-Key mechanism.
- The local `.env` raises `ORBIS_AUTH_RATE_LIMIT` to 200 so repeated E2E runs do not trip the per-IP limit.

## Phase 11 — Production readiness: accounts, e-mail, MFA, import, malware scanning, deploy fixes (2026-12-25)

### Delivered
- **E-mail** (`mail` module): SMTP sender when `ORBIS_SMTP_HOST` is set, otherwise a logging sink; sent only after the transaction commits, asynchronously, failures logged but never failing the action. Invitations, verification, password reset, security notices ("password changed", "two-step sign-in turned on/off") and notification e-mails (per-user opt-out). With a mail server the invitation token is no longer returned to the inviter.
- **Accounts:** forgot/reset password (1-hour single-use token, revokes all sessions, no account enumeration), e-mail verification, change password, notification preferences. V008.
- **Two-step sign-in (TOTP, RFC 6238):** enrolment with QR code, encrypted seed, replay protection, 10 hashed recovery codes, 5-attempt challenges, organization policy `requireMfa` enforced in the JWT filter. V009. `SecretBox` moved to `common` (same key derivation, webhook secrets unaffected).
- **CSV import** for suppliers and products: validate-first, all-or-nothing, per-row errors, BOM/semicolon/quoted-newline support, templates, permission checked even for dry runs. UI dialog on both list pages.
- **Malware scanning** of uploads with ClamAV (clamd INSTREAM), scanned before any other processing, fail-closed. Compose profile `scan`; Terraform sidecar.
- **Stalled approvals:** when no eligible user holds a step's role (segregation of duties considered), owners are notified at once and the event is audited.

### Bugs found and fixed in this phase
- **Security headers missing on the web app.** nginx drops server-level `add_header` in any location that declares its own, so `/` and `/assets/` were served without CSP, X-Frame-Options or HSTS. Now a shared snippet is included everywhere; verified with curl.
- **Terraform would fail at the first deploy:** the Fargate task CPU was the sum of container sizes (1024 + 256 = 1280), which AWS rejects. Explicit `task_cpu`/`task_memory` with validation (verified that 1280 is now refused) plus fit preconditions.
- **E-mail could never leave AWS:** the app security group allowed egress only on 443/5432/6379; an SMTP egress rule is now created with `smtp_host`.
- **Approvals page could show a stale "Nothing is waiting"** for 10 s after the dashboard (shared query + global staleTime). Now refetches on open and polls every 30 s; the frontend tests now run with the production query defaults, and the regression test fails without the fix.
- **The flaky E2E approval test** (noted in Phase 10) was a race in the test: it moved on before the server committed the submission. Reproduced 3/3 right after a backend restart, fixed by waiting for the submit response, then passed 3/3 under the same condition.
- Frontend `api()` would have thrown on 202 responses with an empty body (forgot-password, resend-verification).
- Import reported the wrong spreadsheet row for a conflicting row (off by one).

### Verification (2026-12-25)
| Check | Result |
|---|---|
| Backend `mvn verify` | **172 tests, 0 failures** (new: AccountTest 10, SmtpDeliveryTest 3 with a real in-process SMTP server, MfaTest 7, TotpTest 6 incl. RFC 6238 vectors, ImportTest 8, ClamAvScannerTest 4, StalledApprovalTest 3) |
| Frontend typecheck / Vitest / build / audit | clean / **40 pass** / OK / 0 vulnerabilities |
| Playwright E2E against Docker | **7/7 pass** (new: MFA enrolment + sign-in with an independent Node TOTP, CSV import, forgot password); 3/3 suite runs pass right after a backend restart |
| Live stack checks | security headers on HTML and assets; real ClamAV rejects EICAR (422) and accepts a clean PDF; uploads fail closed (503) with ClamAV stopped; MFA with an independent Python TOTP, replayed code refused |
| Real-data validation (`scripts/realdata/validate.py`) | UCI Online Retail II + City of Chicago vendors: 1,080 POs / 663 paid invoices with injected price, quantity, receipt, tax and total faults: **0 mismatches** against an independent oracle for totals, match exceptions, stock and analytics; re-run after this phase (353 POs): 0 mismatches |
| `terraform fmt -check` / `validate` | pass; never applied |

### Still open
- Needs the owner: a git remote (local commits exist since 2026-12-25), running CI, an AWS account to apply Terraform and rehearse a restore, an SMTP provider with a verified sending domain.
- Product scope not built: SSO (OIDC/SAML), non-PO invoices, multi-currency, budgets/cost centres, payment execution, RFQ/contracts, supplier portal, localisation.

## Phase 12 — Supplier credit notes (2026-12-25)
- Credit notes against approved or paid invoices: returns, price corrections, damage. V010 (`credit_note`, `credit_note_line`).
- Rules: per-line quantity and price capped at the invoice; the cumulative net credit per invoice line can never exceed the line (checked under a row lock on the invoice); tax rate always taken from the invoice line; supplier credit number unique per supplier.
- One-step approval by finance (`INVOICE_OVERRIDE`) with segregation of duties, rejection with a reason, settlement with a reference (`INVOICE_PAY`), audit entries, status history and notifications to finance and to the creator.
- Invoices show `creditedTotal` and `netPayable`; payables outstanding, overdue and aging in analytics are now net of approved credit.
- UI: "Credit notes" panel on the invoice page (enter, submit, approve, reject, settle, cancel); notification links open the invoice. The "Cancel" button no longer appears on approved invoices, which the server always refused.
- Verification: CreditNoteTest 5 (lifecycle and totals, cumulative caps, concurrent submissions, approval rules, tenant isolation). The concurrency test was checked to fail with the row lock removed. Backend **177 tests, 0 failures**; Vitest **43 pass** (3 new).

## Phase 13 — Idempotency-Key (2026-12-25)
- Stripe-style `Idempotency-Key` on every signed-in POST, PUT, PATCH and DELETE (V011 `idempotency_record`, 24-hour retention, hourly clean-up). A retry gets the first response replayed (`Idempotent-Replayed: true`); the same key for a different request answers 422; a retry while the original is still running answers 409; a request that died mid-way can be taken over after 5 minutes. Keys are per user; 401/403/429/5xx are not kept.
- The reservation is committed outside the business transaction, so simultaneous retries cannot both run the action.
- Web client: a fresh key per action, and one automatic retry with the same key when the connection drops (never on HTTP errors).
- Verification: IdempotencyTest 7 (replay, mismatched reuse, per-user scope, which refusals are kept, 6 simultaneous retries create exactly one supplier, stale takeover and expiry, multipart CSV import); Vitest api client tests 2 new. Live through nginx: the second POST with the same key is replayed and one supplier exists.
- After phases 12 and 13: backend **184 tests, 0 failures**; Vitest **45 pass**; Playwright **8/8** against the rebuilt Docker stack (new: credit note entered by procurement, approved by finance from the notification, settled; net payable 47.60).

## Phase 14 — Signed-in devices and organization export (2026-12-25)
- **Sessions** (V012 `user_session`): every sign-in is a device with browser, address, sign-in and last-use time. Access tokens carry the session id (`sid`) and the JWT filter checks it, so signing a device out, logging out, refresh-token reuse, a password reset or disabling a user ends access **at once** instead of when the 10-minute access token expires. Users can sign out single devices or all others (audited). Existing refresh-token families were migrated into sessions.
- Fixed: changing the password revoked the caller's own refresh token too, so the person was thrown out about 10 minutes later. Now this device stays signed in and all others are signed out.
- **Organization export** for owners (new permission `DATA_EXPORT`): ZIP with one JSON file per table, the uploaded documents and a manifest, in one consistent snapshot; credentials stripped; audited; rate-limited. UI: "Signed-in devices" on My account, "Export all data" in Settings → Organization.
- Verification: SessionTest 5, DataExportTest 3 (contents match the database, no credentials or other-tenant data in the archive, documents byte-identical, owners only, schema coverage). Vitest 5 new.
- **Bug found by the new E2E test, present since the first commit:** the API wrote decimals as JSON numbers while the web app expects strings. The forms that prefill decimals crashed: Settings → Organization for every user, the new-invoice dialog when it loads the order lines, and the edit forms for invoices, orders, requisitions and products. The Vitest mocks used strings, so they never showed it. Decimals are now exact strings everywhere (`JsonConfig`), the frontend helper tolerates numbers as a second guard, and `DecimalJsonTest` pins the contract (3 × 0.10 is "0.30", not 0.30000000000000004).
- Also fixed in the E2E suite: the forgot-password test could type into the sign-in page's e-mail field before the reset form appeared (failed once under load, passed 4/4 alone); it now waits for the reset form.
- Verification after phase 14: backend **193 tests, 0 failures**; Vitest **50 pass**; Playwright **10/10** twice in a row against the rebuilt stack (new: remote sign-out of a second browser, which then lands on the sign-in page; owner export downloads a valid ZIP).


## Phase 15 — Deleting an organization, erasing a person (2026-12-25)
- V013: status `DELETION_PENDING`, `purge_after`, `app_user.erased_at`; the append-only triggers on `audit_log` and `stock_movement` allow a delete (or an audit-value rewrite) only for the one tenant a transaction declared.
- Owners delete the organization with password and name; everyone is locked out at once, background jobs skip it, the platform can restore it for 30 days, then everything including documents is purged. Owners erase a disabled person's personal data while keeping the records. UI: "Delete organization" in Settings → Organization, "Erase data" in Users, "Restore" on the platform page.
- Verification: DataProtectionTest 3 (full lifecycle with a second tenant untouched, erasure, triggers still refuse outside a declared purge). Vitest 3 new.
- See `docs/roadmap.md` for everything still to build.

## Phase 16 — Invoices without a purchase order (2026-12-25)
- V014: `invoice.purchase_order_id`, `invoice_line.po_line_id` and `credit_note.purchase_order_id` become optional; lines get a spend `category` (required when there is no order line).
- Services, utilities and subscriptions are invoiced against a supplier directly, in the organization's or a chosen currency; no three-way match (the stated total is still checked), always invoice approval, duplicate supplier numbers still refused, credit notes work as usual. Finance analytics show non-PO spend by category; the invoice CSV export keeps them.
- UI: "Without a purchase order" in the new-invoice dialog with category suggestions; detail and list show "No PO".
- Verification: NonPoInvoiceTest 3; InvoiceTest and CreditNoteTest unchanged and green. Vitest 2 new (55 total).

## Phase 17 — Payment runs with SEPA files (2026-12-25)
- V015: supplier and organization `iban`/`bic`; `payment_run` and `payment_run_item` (an invoice in at most one live run, enforced by a partial unique index).
- Finance chooses approved invoices (amount = net of approved credit notes), creates a run, downloads a SEPA pain.001.001.09 file or a CSV, uploads it to the bank and confirms; confirming marks the invoices paid with the run number as reference. Four-eyes confirmation under segregation of duties; stale runs are refused. IBAN checksum (ISO 13616) and BIC validation on suppliers and the organization, also in the browser.
- UI: Finance → Payments (list, new run with filters, detail with downloads, confirm, cancel); IBAN/BIC on the supplier form; "Bank account for supplier payments" in Settings → Organization.
- Verification: PaymentRunTest 3: the generated file is validated against the ISO 20022 pain.001.001.09 XSD (the schema as generated by ISO's Standards Editor, kept in test resources), plus totals, credit-note netting, transliteration, four-eyes, stale run, cancel/reuse, currencies, tenant isolation. Vitest 3 new (58 total).

## Phase 18 — Budgets (2026-12-25)
- V016: `budget` (department, year, amount), `purchase_order.department` (back-filled from requisitions), `invoice.department`, `organization.budget_blocking`.
- Committed and spent are computed from orders, invoices and credit notes, never stored, so they cannot drift. Requisitions, orders and invoices without an order are checked on submit: warn (audit, history note, notification to finance) or block, per organization. New permission `BUDGET_MANAGE` (owner, finance manager).
- UI: Finance → Budgets (per year, bars, set/edit/delete); remaining-budget hint in the requisition, order and non-PO invoice forms; department on orders and non-PO invoices; "Block spending over budget" in Settings.
- Verification: BudgetTest 3 (commit → spend on invoicing, warn path with audit/notification/history, blocking for requisitions and invoices, tenant isolation). Vitest 2 new (60 total).

## Phase 19 — Multiple currencies (2026-12-25)
- V017: `exchange_rate` and the SQL function `orbis_to_base(tenant, currency, date, amount)`, used by analytics and budgets so every total is in the base currency.
- Rates by hand or imported from the ECB daily reference rates (EUR organizations, explicit button, XML parsed with DTDs and external entities disabled). Orders can be placed in any currency. Approval bands compare the converted amount; without a rate the strictest band applies. Fixed on the way: dashboard and reports formatted every amount as EUR regardless of the organization's currency.
- Verification: CurrencyTest 2 (rate by date, replacement, unconverted reporting, strict band without rate, normal band with rate, blocking without rate, ECB import and inversion, non-EUR refusal, tenant isolation). Vitest 2 new (62 total).

## Phase 20 — End-to-end verification (2026-12-25)
- Backend 211 tests (two failures traced to laptop standby and to a test predating multi-currency; both fixed and passing), frontend 62, Playwright 11 (new: service invoice → payment run → four-eyes confirmation → SEPA file → budget).
- Real-data harness with all new features: 0 mismatches. Load test: 422 req/s at 50 users, 0 errors, p95 272 ms. Backup restore rehearsed: identical row counts and figures.
