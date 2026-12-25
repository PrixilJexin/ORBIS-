-- Exchange rates maintained by the organization: one unit of `currency` is worth `rate` units of the organization's base currency,
-- from `rate_date` until the next rate. Orders and invoices keep their own currency; reports and budgets convert at the document date.
CREATE TABLE exchange_rate (
  id UUID PRIMARY KEY,
  tenant_id UUID NOT NULL REFERENCES organization(id),
  currency CHAR(3) NOT NULL,
  rate_date DATE NOT NULL,
  rate NUMERIC(19,8) NOT NULL CHECK (rate > 0),
  source VARCHAR(16) NOT NULL CHECK (source IN ('MANUAL','ECB')),
  created_at TIMESTAMPTZ NOT NULL,
  updated_at TIMESTAMPTZ NOT NULL,
  version BIGINT NOT NULL DEFAULT 0,
  UNIQUE (tenant_id, currency, rate_date)
);

-- Amount in the organization's base currency at the rate valid on the given date; NULL when no rate is known.
CREATE OR REPLACE FUNCTION orbis_to_base(p_tenant UUID, p_currency CHAR(3), p_date DATE, p_amount NUMERIC) RETURNS NUMERIC
LANGUAGE sql STABLE AS $$
  SELECT CASE
    WHEN p_amount IS NULL THEN NULL
    WHEN p_currency = (SELECT currency FROM organization WHERE id = p_tenant) THEN p_amount
    ELSE round(p_amount * (SELECT rate FROM exchange_rate
                            WHERE tenant_id = p_tenant AND currency = p_currency AND rate_date <= p_date
                            ORDER BY rate_date DESC LIMIT 1), 2)
  END
$$;
