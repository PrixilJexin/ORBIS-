# ORBIS Architecture

ORBIS is a **modular monolith**: one deployable Spring Boot application with strictly separated business modules, one PostgreSQL database (shared schema, `tenant_id` column), Redis for caching/short-lived state, and an S3-compatible object store for documents.

## System context

```mermaid
flowchart LR
  U[Browser: React SPA] -->|HTTPS| N[Nginx reverse proxy]
  N -->|static| FE[Frontend assets]
  N -->|/api| API[ORBIS Backend - Spring Boot 3 / Java 21]
  API --> PG[(PostgreSQL 16)]
  API --> R[(Redis)]
  API --> S3[(S3-compatible: S3Mock locally, AWS S3 in production)]
  API -->|SMTP optional| M[Mail server]
  API -->|signed webhooks| EXT[External systems]
  API -.simulated.-> SAP[SAP adapter - local stub]
```

## Module map (backend packages under `com.orbis`)

```mermaid
flowchart TB
  subgraph platform[Cross-cutting]
    security; tenancy; audit; common[common: errors, money, paging]
  end
  identity --> organization
  organization --> user
  supplier --> procurement
  procurement --> workflow
  procurement --> inventory
  inventory --> goodsreceipt
  goodsreceipt --> invoice
  invoice --> matching
  matching --> workflow
  workflow --> notification
  analytics -. read-only aggregates .-> procurement & inventory & invoice
  integration -. consumes domain events .-> procurement & inventory
  platform --- identity
```

Rules:
- Each module package has `api` (controllers, DTOs), `application` (services, transaction boundaries), `domain` (entities, domain rules), `infra` (repositories, adapters).
- Modules talk to each other only through application-service interfaces or Spring application events (never another module's repository). This is enforced with ArchUnit tests, which is what keeps later extraction into services feasible.
- Controllers contain no business logic; entities are never returned from the API.

## Request flow and tenancy

```mermaid
sequenceDiagram
  participant C as Client
  participant F as JwtAuthFilter
  participant T as TenantContext
  participant S as Application service
  participant R as Repository
  C->>F: Bearer access token
  F->>T: set(tenantId, userId, roles) from token claims, verified against DB user
  F->>S: request
  S->>R: findByIdAndTenantId(id, tenant)
  R-->>S: entity or empty (-> 404, never 403 to avoid leaking existence)
  S-->>C: DTO
```

Tenant isolation (details in [security.md](security.md)): tenant comes only from the authenticated principal; every tenant-owned entity extends `TenantOwnedEntity`; repositories expose only tenant-scoped finders; Hibernate `@Filter` is a second line of defence; async jobs carry an explicit `TenantScope` that is restored and cleared in a `finally`.

## Proposed folder structure

```
ORBIS/
  backend/            Maven, Java 21, Spring Boot
    src/main/java/com/orbis/{common,security,tenancy,audit,identity,organization,user,
                            supplier,procurement,inventory,goodsreceipt,invoice,
                            matching,workflow,notification,analytics,integration}
    src/main/resources/db/migration/   Flyway V###__*.sql
  frontend/           Vite + React 19 + TS strict + Tailwind
    src/{app,components/ui,features/<module>,lib,routes}
  infra/terraform/{modules,envs/dev,envs/prod}
  docker/             nginx.conf, compose helpers
  docs/               architecture, database, api, security, testing, deployment, adr/
  .github/workflows/
  docker-compose.yml  .env.example  PROJECT_STATUS.md
```

## Key decisions
See [adr/](adr/). Summary: modular monolith (0001), shared-schema multi-tenancy (0002), JWT access + rotating refresh cookie (0003), `NUMERIC(19,4)`/`BigDecimal` money (0004), explicit relational schema with per-tenant numbering via counter table (0005), simulated SAP adapter behind a port (0006).

## Acceptance criteria (per phase gate)
A phase is "done" only when: Flyway migrations apply on a clean PostgreSQL (Testcontainers); module tests pass in `mvn verify`; negative tests (authz, cross-tenant) exist for every new endpoint group; frontend type-check and tests pass; `PROJECT_STATUS.md` states exactly what was executed and its result.
