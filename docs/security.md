# ORBIS Security Model

This document describes what is **implemented and tested**, followed by the Phase 9 review (what was checked, what was found and fixed) and the limitations that remain. Anything not listed as implemented should be assumed absent.

## Authentication
- Passwords: BCrypt, cost 12. Minimum 12 characters (max 128). No plaintext is stored or logged.
- Access token: JWT (HS256) with a secret of at least 48 characters from the environment (startup fails otherwise). 10-minute lifetime. Claims are only `sub` (user) and `tid` (tenant); **roles are not trusted from the token** — the filter reloads the user and the organization status on every request, so a disabled user or suspended organization loses access immediately. The SPA keeps the token in memory only.
- Refresh token: opaque 256-bit random value, stored only as a hash, sent as the `orbis_refresh` cookie (`HttpOnly`, `SameSite=Strict`, `Secure` unless explicitly turned off for local HTTP, path `/api/v1/auth`). It rotates on every use; presenting an already-rotated token revokes the whole token family (reuse detection).
- CSRF: the API is bearer-token based and not exposed to CSRF. The two cookie-based endpoints (`/auth/refresh`, `/auth/logout`) additionally require a custom `X-Requested-With` header, which a cross-site form cannot send, on top of `SameSite=Strict`.
- Brute-force protection (rate limits, all return 429):
  - sign-in, registration and invitation acceptance: 20 per minute per client IP (`ORBIS_AUTH_RATE_LIMIT`);
  - sign-in: 10 per minute per account, regardless of source IP (`ORBIS_LOGIN_ACCOUNT_RATE_LIMIT`), so a distributed guessing attempt against one account is slowed too;
  - refresh: 240 per minute per IP (tokens are 256-bit random, so this only bounds abuse, and is high so offices behind one address keep working);
  - API keys: 120 per minute per key.
  Limits live in Redis (`ORBIS_RATE_LIMIT_STORE=redis`, default in Compose and AWS) so they hold across backend instances. If Redis is unreachable each instance falls back to its own in-memory limiter rather than switching protection off.
- **Client IP behind proxies.** The backend runs behind nginx and, on AWS, a load balancer, so the TCP peer is always a proxy. Tomcat resolves the client from `X-Forwarded-For` only through proxies in private ranges and uses the right-most untrusted entry, so addresses a client invents on the left are ignored. This is covered by `ProxyHeadersTest`.
- **Two-step sign-in (TOTP, RFC 6238)** with any authenticator app. The seed is AES-256-GCM encrypted at rest (`ORBIS_DATA_KEY`), a 30-second code is accepted with one step of clock drift and **never twice** (the last used step is stored), and 10 single-use recovery codes are stored only as hashes. A correct password on such an account yields no session, only a 5-minute challenge that dies after 5 wrong codes. Turning it off needs the password and a code. Owners can make it mandatory for the organization: until a user enrols, the JWT filter answers every non-auth call with 403 `MFA_SETUP_REQUIRED`.
- **Password reset** by e-mail: a random single-use token, stored as a hash, valid for 1 hour; a new request invalidates older links; using it revokes every refresh token of the user and sends a "password changed" notice. `forgot-password` always answers 202 with the same body and sends mail asynchronously after commit, so neither the answer nor its timing reveals whether an address has an account; it is limited per client IP and to 3 per minute per target address. Disabled users and suspended organizations receive nothing.
- **E-mail verification** after registration (48-hour single-use link). Invited users are verified when they accept an invitation that was delivered by e-mail. Unverified users can work but see a reminder.
- **Password change** requires the current password and signs out all other sessions.
- Not implemented: account lockout lists, SSO/OIDC/SAML.

## Authorization
Roles: `PLATFORM_ADMIN`, `ORG_OWNER`, `PROCUREMENT_MANAGER`, `DEPARTMENT_MANAGER`, `FINANCE_MANAGER`, `WAREHOUSE_MANAGER`, `EMPLOYEE`.

The backend enforces **permissions** (31 of them, for example `SUPPLIER_WRITE`, `PO_WRITE`, `APPROVAL_DECIDE`, `INVOICE_OVERRIDE`, `STOCK_ADJUST`, `INTEGRATION_MANAGE`). They are mapped from roles in one `RolePermissions` table and checked with `@PreAuthorize("hasAuthority('…')")` on the application services — not on controllers — so every entry point (REST, public API, scheduled jobs) goes through the same check. The frontend only hides what a role cannot use; it is never the control.

- `ORG_OWNER` holds every business permission, and nothing from the platform. `PLATFORM_ADMIN` holds only `PLATFORM_MANAGE` (list, suspend and reactivate organizations) and cannot read any tenant's business data.
- **Segregation of duties** (organization setting, on by default): the submitter of a requisition, purchase order or invoice cannot approve it; the person who created an invoice cannot override its match exceptions.
- **Approval chains** are configurable per organization and amount band. Approval tasks that pass their deadline are escalated once (an atomic database update, so two instances cannot both escalate), notifying the organization owner and the submitter.
- API keys authenticate only on `/api/v1/public/**`, are read-only, limited to the scopes chosen at creation, and carry no roles. A user's JWT is refused on the public surface and a key is refused everywhere else.

## Tenant isolation
1. The tenant id comes from the verified principal. Request bodies and parameters never carry it.
2. Every tenant entity extends `TenantOwnedEntity` (immutable `tenant_id`). Repositories extend `TenantRepository`, which is deliberately **not** a `CrudRepository`: it has no `findById`, `findAll` or `delete`, so a query without a tenant cannot be written by accident. `ArchitectureTest` fails the build if a repository bypasses this, if controllers touch repositories, or if modules reach into each other's internals.
3. Ids inside requests (supplier, product, warehouse, purchase-order line …) are re-validated to belong to the caller's tenant.
4. Cross-tenant lookups answer **404**, not 403, so existence is not revealed.
5. Scheduled and asynchronous work (escalation, webhook delivery) carries the tenant explicitly in every query.
6. Composite foreign keys `(tenant_id, id)` in the schema reject cross-tenant references even from raw SQL.
7. Tests: `TenantIsolationTest`, `ProcurementTenantIsolationTest`, and cross-tenant negative cases in the supplier, inventory, receiving, invoice, attachment, notification, analytics, integration and webhook tests.

## Input, output and transport
- Bean Validation on every request DTO; unknown JSON properties are rejected; all SQL is parameterized (JPA and `JdbcTemplate` with bound parameters).
- Errors are RFC 7807-style bodies with a correlation id. Stack traces and exception messages are never returned; the global handler logs the details once.
- The API sends a strict CSP (`default-src 'none'`), `X-Frame-Options: DENY`, `nosniff` and `Referrer-Policy: no-referrer`. nginx adds the same plus a CSP for the SPA (`default-src 'self'`, no inline scripts, `object-src 'none'`, `base-uri`/`form-action` `'self'`), `Permissions-Policy` and HSTS. CORS only allows the configured origins.
- The SPA renders all data through React (escaped by default); it never uses `dangerouslySetInnerHTML`.
- CSV exports neutralise spreadsheet formulas: text starting with `=`, `+`, `-`, `@`, tab or carriage return is prefixed with an apostrophe.
- On AWS TLS ends at the load balancer (TLS 1.2+/1.3 policy, HTTP redirects to HTTPS); data stores accept only encrypted connections.

## Files
Every upload is first **scanned for malware by ClamAV** (clamd INSTREAM, `ORBIS_CLAMAV_HOST`) before anything else reads it; infected files are rejected with 422 `MALWARE_DETECTED` and logged. The scanner **fails closed**: if it is configured but unreachable, uploads are refused with 503 instead of being stored unscanned. Without `ORBIS_CLAMAV_HOST` scanning is off and a warning is logged at start-up. Then: PDF, PNG and JPEG only, **detected from the file content** (the declared type and extension are ignored), up to 10 MB, at most 20 documents per record. The storage key is server-generated (`<tenant>/<uuid>`), the original filename is sanitised and kept only as metadata, a SHA-256 is stored, and the content is never executed or rendered by the server. Downloads are streamed through the API after a permission check on the owning record, with `Cache-Control: no-store` and `nosniff`. Buckets are private, versioned, encrypted and refuse non-TLS access.

## Integrations
- API keys: `orbis_<prefix>_<secret>`; only a SHA-256 hash is stored; the full key is shown once; optional expiry, revocation, scopes, per-key rate limit; failures are written to the integration log.
- Webhooks: payloads are signed with HMAC-SHA256 over `timestamp + "." + body` (replay-resistant for receivers that check the timestamp). Signing secrets are encrypted at rest with AES-256-GCM and shown once. Delivery uses an outbox written in the same transaction as the business event, exponential back-off, a lease so two instances never send the same delivery, no redirects, and timeouts.
- **SSRF protection** (`UrlGuard`): HTTPS only; no credentials in URLs; loopback, private, link-local (including the cloud metadata address), carrier-grade NAT, multicast and unique-local addresses are refused — checked when the endpoint is saved **and again immediately before every delivery**, so a hostname that later resolves to an internal address is caught. The ECS security group additionally only allows outbound 443.
- The SAP adapter is a **simulation**: it builds IDoc-style payloads for preview and never connects to or sends anything to an SAP system.

## Audit and secrets
- `audit_log` is append-only: the application role has `INSERT`/`SELECT` only and a trigger rejects `UPDATE`/`DELETE`. Entries carry user, action, entity, before/after values and the correlation id. Fields on a deny-list (passwords, tokens, secrets, bank references) are dropped before an entry is written.
- No secrets are committed. `.env.example` holds placeholders only; `.env` is git-ignored. On AWS the JWT secret, data key and Redis URL are generated by Terraform into Secrets Manager and injected into the task; the database password is generated and rotated by RDS and never appears in Terraform state or code.
- Container images run as a non-root user; ECR scans on push and tags are immutable.

## Production profile
`SPRING_PROFILES_ACTIVE=prod`: JSON logs with correlation ids, Swagger UI off, actuator limited to `health` and `info`, `Secure` cookies, no seeded data. The generated default Spring user is disabled in all profiles.

---

## Phase 9 security review

Scope: the authentication flow, every controller's permission and tenant handling, file upload and download, webhook delivery, the nginx/ALB/ECS deployment, and the supply chain.

| # | Finding | Severity | Resolution |
|---|---|---|---|
| 1 | All per-IP rate limits keyed on the TCP peer. Behind nginx (and the ALB) that is the proxy, so every user would have shared **one** bucket: either everyone is throttled together or, with a high limit, no one is. | High | Tomcat's remote-IP handling now resolves the client from `X-Forwarded-For` through trusted private proxies; nginx appends to the header instead of overwriting it. `ProxyHeadersTest` proves per-client limiting and that forged left-hand entries are ignored. |
| 2 | Rate limiter state was per process, so N instances allowed N times the limit. | Medium | Redis-backed sliding window (atomic Lua script) with in-memory fallback. `RedisRateLimiterTest` runs against a real Redis, including a concurrency and a Redis-down case. |
| 3 | Guessing passwords for one account from many IPs was not slowed. | Medium | Per-account limit on sign-in (see above), tested. |
| 4 | Refresh shared the strict sign-in limit, which would lock out offices behind one NAT address. | Medium | Separate, higher refresh limit. |
| 5 | Spring Boot generated a default in-memory user and logged its password at startup. Unused, but a needless credential source. | Low | `UserDetailsServiceAutoConfiguration` excluded. |
| 6 | nginx lacked `Permissions-Policy`, HSTS, `connect-src`, `object-src`, `base-uri`, `form-action`; hashed assets were not marked cacheable and `index.html` was not marked revalidate. | Low | Added in `nginx.conf.template`. |
| 7 | Browser tests found that the UI sent requisitions without fields the API requires (department, required date, justification, unit); the API correctly rejected them. | Low (functional) | Form validation now mirrors the API; a Playwright test covers the flow. |
| 8 | Dependency audit: `npm audit --omit=dev` reports 0 vulnerabilities for the SPA. CI repeats it and adds a Trivy filesystem scan (vulnerabilities, secrets, misconfiguration) and CodeQL for Java and TypeScript. | — | Automated on every pull request. |
| 9 | Secrets scan of the repository for hard-coded credentials. | — | None found outside test fixtures and `change-me` placeholders. |

Checked and found sound: permission checks on all service entry points; 404 for cross-tenant ids; invoice/receipt/PO row locking against double booking; duplicate delivery-note and supplier-invoice-number protection; no raw string SQL; file type sniffing; webhook SSRF checks at save and send time; audit table immutability.

### Known limitations (not yet addressed)
- **No SSO (OIDC/SAML).** Two-step sign-in, password reset and e-mail delivery exist (see Authentication). Without an SMTP server configured, invitation links are shown to the inviter instead of being mailed.
- The access token is a stateless JWT valid for up to 10 minutes; user/organization status is re-checked on each request, but a token is not individually revocable inside that window.
- The Content-Security-Policy allows inline **styles** (`style-src 'unsafe-inline'`) because the charting library sets them; scripts are not inline.
- HS256 with one shared secret. Key rotation requires a redeploy (existing sessions would end).
- Malware scanning depends on ClamAV signatures, which do not catch every threat; the type allow-list and no-execute handling remain as further layers.
- WAF rules and the AWS deployment have been **validated (`terraform validate`) but never applied** to a real account, so their behaviour in production is untested.
- OWASP ZAP or a third-party penetration test has not been run.
