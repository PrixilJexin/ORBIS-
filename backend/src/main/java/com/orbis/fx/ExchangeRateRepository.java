package com.orbis.fx;

import com.orbis.tenancy.TenantRepository;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

interface ExchangeRateRepository extends TenantRepository<ExchangeRate> {
    Optional<ExchangeRate> findByIdAndTenantId(UUID id, UUID tenantId);

    Optional<ExchangeRate> findByTenantIdAndCurrencyAndRateDate(UUID tenantId, String currency, LocalDate rateDate);

    Optional<ExchangeRate> findFirstByTenantIdAndCurrencyAndRateDateLessThanEqualOrderByRateDateDesc(UUID tenantId, String currency, LocalDate date);

    List<ExchangeRate> findTop500ByTenantIdOrderByRateDateDescCurrencyAsc(UUID tenantId);

    long deleteByIdAndTenantId(UUID id, UUID tenantId);
}
