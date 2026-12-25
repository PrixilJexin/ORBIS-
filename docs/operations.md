# Operating ORBIS

## Run locally
```
cp .env.example .env        # then replace every change-me / replace-me value
docker compose up --build   # UI on http://localhost:8081, API on http://localhost:8080
```
Services: PostgreSQL 16, Redis 7 (shared rate limits), S3Mock (documents), the Spring Boot backend and nginx serving the React build and proxying `/api/`. Flyway applies migrations on start. The `dev` profile enables Swagger UI at `http://localhost:8080/swagger-ui.html`.

## Configuration
| Variable | Purpose | Default |
|---|---|---|
| `POSTGRES_DB`, `POSTGRES_USER`, `POSTGRES_PASSWORD` | database | — (password required) |
| `ORBIS_JWT_SECRET` | signs access tokens; ≥ 48 characters, startup fails otherwise | required |
| `ORBIS_DATA_KEY` | encrypts webhook secrets at rest; falls back to a key derived from the JWT secret | empty |
| `ORBIS_COOKIE_SECURE` | `Secure` flag on the refresh cookie; keep `true` behind HTTPS | `true` |
| `ORBIS_ALLOWED_ORIGINS` | CORS origins | `http://localhost:8081` |
| `ORBIS_RATE_LIMIT_STORE` | `redis` (shared) or `memory` (per instance) | `redis` in Compose |
| `ORBIS_AUTH_RATE_LIMIT`, `ORBIS_LOGIN_ACCOUNT_RATE_LIMIT`, `ORBIS_REFRESH_RATE_LIMIT` | per-minute limits (IP, account, refresh) | 20 / 10 / 240 |
| `S3_ENDPOINT`, `S3_BUCKET`, `S3_ACCESS_KEY`, `S3_SECRET_KEY` | S3-compatible storage; leave endpoint and keys empty on AWS to use the task role | S3Mock |
| `SPRING_PROFILES_ACTIVE` | `dev` or `prod` (JSON logs, no Swagger) | `dev` |
| `SMTP_HOST`, `SMTP_PORT`, `SMTP_USER`, `SMTP_PASSWORD` (backend: `ORBIS_SMTP_*`) | mail relay for invitations, password reset, verification and notification e-mails; STARTTLS is required (`ORBIS_SMTP_STARTTLS=false` only for a local catcher). Empty host: nothing is sent, mails are logged (subject only; body at DEBUG) and invitation links are shown to the inviter | empty |
| `MAIL_FROM` (`ORBIS_MAIL_FROM`) | sender address; must be verified with the provider (for SES: a verified domain with SPF/DKIM) | `ORBIS <no-reply@localhost>` |
| `PUBLIC_BASE_URL` (`ORBIS_PUBLIC_BASE_URL`) | address of the web app used in links inside e-mails | `http://localhost:8081` |
| `ORBIS_CLAMAV_HOST`, `ORBIS_CLAMAV_PORT` | clamd for malware scanning of uploads; empty disables scanning (warning at start-up). Locally: `ORBIS_CLAMAV_HOST=clamav docker compose --profile scan up` | empty / 3310 |

## Tests
| Layer | Command | What it covers |
|---|---|---|
| Backend | `cd backend && mvn verify` | unit, architecture rules and integration tests against real PostgreSQL, S3Mock and Redis (Testcontainers; Docker must be running) |
| Frontend | `cd frontend && npm test` (also `npm run lint`, `npm run typecheck`, `npm run build`) | API client, forms, role-aware navigation, approvals, invoice match view |
| End to end | start the stack, then `cd e2e && npm ci && npx playwright install chromium && npx playwright test` | real browser: registration, supplier, invitations, requisition → approval by a second user → purchase order |

`ORBIS_AUTH_RATE_LIMIT` may need raising (for example `200`) when the end-to-end suite is run repeatedly against the same stack, because it signs in many times a minute from one address.

## Deploy to AWS (Terraform)
`infra/terraform` creates a VPC with public and private subnets, an HTTPS-only application load balancer with WAF, an ECS Fargate service (nginx and the backend in one task), RDS PostgreSQL 16 (encrypted, Multi-AZ, automated backups, RDS-managed password), ElastiCache Redis (TLS, auth token), a private versioned S3 bucket, ECR repositories, Secrets Manager entries, CloudWatch logs and alarms. See `.github/workflows/deploy.yml` for the pipeline (OIDC role, no stored AWS keys; manual approval via the `production` environment).

```
cd infra/terraform
terraform init -backend-config=... (see versions.tf)
cp terraform.tfvars.example prod.tfvars   # certificate_arn, alarm_email, allowed_origins, image_tag
terraform apply -var-file=prod.tfvars
```
**Status:** the configuration passes `terraform fmt` and `terraform validate` in CI. It has **not been applied to a real AWS account**, so expect to tune it on first use (quotas, certificate validation, costs). A single task runs nginx and the backend side by side, so the two scale together; split them if the UI needs to scale independently.

### Rollout and rollback
The service uses a rolling deployment (100 % healthy minimum) with the ECS **deployment circuit breaker**: a release whose tasks never become healthy is rolled back automatically. Database migrations are forward-only Flyway scripts; ship schema changes in an additive, backwards-compatible way (add, then migrate, then remove in a later release) so the previous version keeps working during a rollout and after a rollback.

### Backups and recovery
RDS keeps automated backups (14 days by default) and a final snapshot on deletion; point-in-time restore creates a new instance, then point the `SPRING_DATASOURCE_URL` at it. S3 versioning keeps old versions of documents for 90 days. Rehearse the restore before relying on it, and after major releases.

Rehearsal on the local stack (done 2026-12-25 with real-data volumes):
```sh
docker exec orbis-postgres-1 sh -c 'pg_dump -U "$POSTGRES_USER" -d "$POSTGRES_DB" -Fc -f /tmp/orbis.dump'
docker exec orbis-postgres-1 sh -c 'createdb -U "$POSTGRES_USER" orbis_restore && pg_restore -U "$POSTGRES_USER" -d orbis_restore --no-owner /tmp/orbis.dump'
```
Then compare row counts per table between the two databases, start a second backend with `SPRING_DATASOURCE_URL=jdbc:postgresql://postgres:5432/orbis_restore`, sign in and compare a dashboard. Drop `orbis_restore` afterwards.

### Load
`python -I scripts/load/load.py --domain <organization domain> --users 50 --seconds 90` runs a mix of list, detail, search, dashboard, report, budget and order-creation calls and prints p50/p95/p99 per operation. Local result (laptop, Docker Desktop): 422 req/s, 0 errors, p95 272 ms.

## Monitoring
- **Health:** `GET /actuator/health` (liveness and readiness probes under `/actuator/health/{liveness,readiness}`); the load balancer, ECS and Docker all use it.
- **Logs:** with `SPRING_PROFILES_ACTIVE=prod` each line is one JSON object including the request's correlation id, which is also returned to clients in error bodies and as `X-Correlation-Id`. In CloudWatch Logs Insights:
  ```
  fields @timestamp, message, correlationId | filter log.level = "ERROR" | sort @timestamp desc
  ```
- **Alarms (SNS e-mail):** target 5xx, unhealthy hosts, p95 latency > 2 s, ECS CPU and memory > 85 %, RDS CPU > 80 % and free storage < 5 GiB, and unexpected exceptions (the global handler's "Unhandled error" line).
- **Business signals** to watch in the application: invoices with match exceptions, overdue approvals (escalations are notified in-app and audited), failed webhook deliveries (Integrations → Webhooks → Deliveries).
- Prometheus metrics are **not** exposed; metrics come from CloudWatch (ALB, ECS Container Insights, RDS).

## Known operational gaps
Documented in `PROJECT_STATUS.md` under "Known limitations": JWT secret rotation requires a redeploy, no distributed tracing, the AWS stack is unapplied.

### E-mail
Delivery happens after the database transaction commits, on a background thread; a failed delivery is logged (`Mail to … could not be delivered`) and never fails the user's action. Alert on that log line. On AWS, Terraform opens outbound SMTP (`smtp_port`) only when `smtp_host` is set and stores the password in Secrets Manager (`TF_VAR_smtp_password`).

### Malware scanning
On AWS ClamAV runs as a sidecar in the same task (`enable_malware_scanning`, default on; it needs about 3 GiB, hence the 2 vCPU / 6 GiB task). It updates its signatures over HTTPS. Mirror `clamav/clamav:stable` into ECR to avoid Docker Hub pull limits. While clamd starts (up to a few minutes) uploads answer 503 and everything else works.

### Fargate task size
`task_cpu` / `task_memory` must be a valid Fargate pair; Terraform rejects other CPU values and checks that the containers fit. The previous implicit sum of container sizes (1024 + 256 = 1280 CPU) would have been rejected by AWS at the first deploy.
