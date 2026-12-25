# ADR 0004: Decimal money, UTC time

Status: accepted

Decision: NUMERIC(19,4) and BigDecimal everywhere; explicit RoundingMode.HALF_UP at line level, totals are sums of rounded lines; TIMESTAMPTZ in UTC, converted to the organization time zone in the UI.

Consequences: reproducible totals; invoice and PO arithmetic share one Money helper.
