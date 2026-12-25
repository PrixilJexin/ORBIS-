# Contributing to ORBIS

## Setup
- Java 21, Maven 3.9, Node 20+, Docker (Testcontainers and the compose stack need it).
- `cp .env.example .env` and set `ORBIS_JWT_SECRET` (48+ characters) and `ORBIS_DATA_KEY`. Never commit `.env`.

## Rules that are enforced
- **Tenancy:** tenant ids come only from the authenticated principal. Tenant-owned entities extend `TenantOwnedEntity` and their repositories `TenantRepository`. `ArchitectureTest` fails the build on violations.
- **Money and quantities:** `BigDecimal` on the server, strings in JSON and in the UI. No floating point. The server computes all totals.
- **Authorization:** every service method that reads or changes data carries `@PreAuthorize` with a named permission (`RolePermissions`). Cross-tenant access answers 404.
- **Schema:** change it only through a new Flyway migration; never edit an applied one.
- **Secrets:** nothing hardcoded; add new settings to `.env.example` and `docs/operations.md`.
- **Never weaken security to make a test pass.** Fix the test or the code.

## Workflow
1. Branch from `main`, keep changes focused.
2. Add or update tests with the change (integration tests for backend behaviour, Vitest for UI logic, Playwright for end-to-end flows).
3. Run before opening a PR:
   ```bash
   cd backend && mvn verify
   cd frontend && npm test && npx tsc -b && npm run build
   ```
4. Update the relevant document in `docs/` and `PROJECT_STATUS.md` when behaviour or limitations change.
5. Report test results as they are; do not claim a run that did not happen.

## Style
- Backend: package per module (`com.orbis.<module>`), no cross-module repository access.
- Frontend: TypeScript strict, `erasableSyntaxOnly` (no enums or parameter properties), UI primitives in `components/ui.tsx`.
