# ADR 0001: Modular monolith

Status: accepted

Context: 15 business modules, one small team, strong transactional needs (receipt+stock, approval+status).

Decision: single Spring Boot deployable, module packages with api/application/domain/infra layers, cross-module access only via application services or events, enforced by ArchUnit.

Consequences: simple local transactions and deployment; modules can later be extracted because they share no repositories.
