# ORBIS — Enterprise ERP & Business Process Automation Platform

ORBIS is a multi-tenant procure-to-pay platform for manufacturers, distributors and wholesalers. It covers suppliers, requisitions, purchase orders, inventory and warehouses, goods receipts, supplier invoices with **three-way matching**, configurable approval workflows, analytics, an audit trail, and integrations (API keys, signed webhooks, a simulated SAP adapter). Accounts have e-mail verification, password reset, optional or organization-wide **two-step sign-in** (authenticator apps), e-mail notifications, CSV import of suppliers and products, and malware scanning of uploaded documents (ClamAV).

It is a portfolio-grade, working system: real backend, real database, real authentication, real tests. The limits are stated honestly in [Known limitations](#known-limitations).

![Dashboard](docs/screenshots/01-dashboard.png)

## Problem
Mid-sized companies run procurement through e-mail, spreadsheets and disconnected tools. That leads to duplicate payments, unapproved spend and no traceability. ORBIS puts the whole requisition → purchase order → goods receipt → invoice → payment chain under one permissioned, audited workflow.

| Three-way match | Approvals |
|---|---|
| ![Three-way match](docs/screenshots/05-three-way-match.png) | ![Approvals](docs/screenshots/06-approvals.png) |

More screenshots: [reports](docs/screenshots/02-reports.png), [stock](docs/screenshots/03-stock-dashboard.png), [invoices](docs/screenshots/04-invoices.png), [integrations](docs/screenshots/07-integrations.png), [audit log](docs/screenshots/08-audit-log.png).

## Architecture
Modular monolith (Java 21 / Spring Boot 3.5) with a React 19 SPA, PostgreSQL 16, Redis and S3-compatible storage. Shared-schema multi-tenancy; the tenant comes only from the authenticated principal, never from the request. An `ArchitectureTest` enforces tenant scoping and module boundaries.

Details: [architecture](docs/architecture.md) · [database](docs/database.md) · [API](docs/api.md) · [security](docs/security.md) · [operations](docs/operations.md) · [ADRs](docs/adr)

**Stack:** Spring Boot, Spring Security, JPA, Flyway, SpringDoc, Testcontainers · Vite, React, TypeScript (strict), Tailwind, TanStack Query, React Hook Form, Zod, Recharts · Docker, Compose, nginx, GitHub Actions, Terraform (AWS).

## Run it locally
Requirements: Docker, Node 20+ (for the seed script and E2E tests only).

```bash
cp .env.example .env        # then set ORBIS_JWT_SECRET (>= 48 chars) and ORBIS_DATA_KEY
docker compose up --build   # postgres, redis, s3mock, backend, frontend
node scripts/seed-demo.mjs  # optional: demo organization with realistic data (dev only)
```

Open http://localhost:8081. The API docs are served by the backend (SpringDoc).

**Demo credentials (local development only, created by the seed script):** the script prints the organization domain. Users are `owner@…`, `pm@…`, `dm@…`, `fm@…`, `wm@…`, `emp@…` with the password `Demo-Passw0rd-2026`. Do not run the seed against a real environment.

## Tests
```bash
cd backend  && mvn verify                 # unit + Testcontainers integration tests (needs Docker)
cd frontend && npm test && npx tsc -b && npm run build
cd e2e      && npm ci && npx playwright install chromium && npx playwright test   # needs the stack running
python -I scripts/realdata/validate.py --data <dir>   # real-data validation against the running stack (see the script header)
cd infra/terraform && terraform init -backend=false && terraform validate
```
See [PROJECT_STATUS.md](PROJECT_STATUS.md) for the verified results per phase.

## Known limitations
- **The SAP adapter is a simulation.** It builds payload previews and never transmits anything.
- **Terraform has been validated but never applied to AWS**, and the GitHub Actions workflows have not been run (no remote yet).
- No SSO (OIDC/SAML); only PO-backed invoices (no credit notes); single currency per organization; payments are recorded, not executed.
- E-mail needs an SMTP relay (`SMTP_HOST`); without one, mails are only logged and invitation links are shown to the inviter.
- There is no `Idempotency-Key` mechanism; duplicates are prevented by unique business keys and row locks.
- The prod-profile JSON logging has not been exercised in a deployed environment.

## Contributing
See [CONTRIBUTING.md](CONTRIBUTING.md).

## License
MIT — see [LICENSE](LICENSE).
