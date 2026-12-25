# ADR 0005: Document numbering and stock concurrency

Status: accepted

Decision: per-tenant document_sequence row incremented in-transaction; stock updates use SELECT FOR UPDATE on stock_level plus append-only stock_movement written in the same transaction; @Version on aggregates.

Consequences: no duplicate numbers, no lost updates, no stock change without a movement.
