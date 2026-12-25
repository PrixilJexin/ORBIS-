# ADR 0002: Shared database, shared schema, tenant_id column

Status: accepted

Decision: all tenants share tables; tenant_id from the authenticated principal; tenant-scoped repository methods + Hibernate filter + composite FKs + cross-tenant tests.

Alternatives: schema-per-tenant (migration overhead), database-per-tenant (cost). Both can be adopted later for large customers.

Consequences: cheapest to operate; correctness depends on discipline, hence automated guards.
