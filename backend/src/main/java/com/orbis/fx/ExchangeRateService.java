package com.orbis.fx;

import com.orbis.audit.AuditService;
import com.orbis.common.BusinessException;
import com.orbis.organization.OrganizationSettings;
import com.orbis.tenancy.TenantContext;
import jakarta.validation.constraints.*;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.net.URI;
import java.net.URLConnection;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Exchange rates to the organization's base currency, entered by hand or imported from the ECB reference rates. */
@Service
public class ExchangeRateService {
    private final ExchangeRateRepository rates;
    private final OrganizationSettings org;
    private final AuditService audit;
    private final String ecbUrl;

    public ExchangeRateService(ExchangeRateRepository rates, OrganizationSettings org, AuditService audit,
                               @Value("${orbis.fx.ecb-url:https://www.ecb.europa.eu/stats/eurofxref/eurofxref-daily.xml}") String ecbUrl) {
        this.rates = rates;
        this.org = org;
        this.audit = audit;
        this.ecbUrl = ecbUrl;
    }

    public record RateRequest(@NotNull @Pattern(regexp = "[A-Z]{3}") String currency, @NotNull LocalDate rateDate,
                              @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 11, fraction = 8) BigDecimal rate) {}

    public record RateView(UUID id, String currency, String baseCurrency, LocalDate rateDate, BigDecimal rate, ExchangeRate.Source source, Instant updatedAt) {}

    public record ImportResult(LocalDate rateDate, int imported, List<String> currencies) {}

    @PreAuthorize("hasAnyAuthority('ORG_READ', 'ANALYTICS_READ')")
    @Transactional(readOnly = true)
    public List<RateView> list() {
        UUID tid = TenantContext.requireTenantId();
        String base = org.currency(tid);
        return rates.findTop500ByTenantIdOrderByRateDateDescCurrencyAsc(tid).stream().map(r -> view(r, base)).toList();
    }

    @PreAuthorize("hasAnyAuthority('ORG_MANAGE', 'BUDGET_MANAGE')")
    @Transactional
    public RateView set(RateRequest r) {
        UUID tid = TenantContext.requireTenantId();
        String base = org.currency(tid);
        if (r.currency().equals(base)) throw BusinessException.rule("BASE_CURRENCY", r.currency() + " is the organization's own currency; it needs no rate");
        if (r.rateDate().isAfter(LocalDate.now().plusDays(1))) throw BusinessException.rule("RATE_DATE_IN_FUTURE", "A rate cannot be dated in the future");
        ExchangeRate saved = upsert(tid, r.currency(), r.rateDate(), r.rate(), ExchangeRate.Source.MANUAL);
        audit.record(tid, TenantContext.currentUserId(), "EXCHANGE_RATE_SET", "ExchangeRate", saved.getId(), null,
                Map.of("currency", r.currency(), "date", r.rateDate().toString(), "rate", r.rate()));
        return view(saved, base);
    }

    @PreAuthorize("hasAnyAuthority('ORG_MANAGE', 'BUDGET_MANAGE')")
    @Transactional
    public void delete(UUID id) {
        UUID tid = TenantContext.requireTenantId();
        ExchangeRate r = rates.findByIdAndTenantId(id, tid).orElseThrow(() -> BusinessException.notFound("Exchange rate"));
        rates.deleteByIdAndTenantId(id, tid);
        audit.record(tid, TenantContext.currentUserId(), "EXCHANGE_RATE_DELETED", "ExchangeRate", id,
                Map.of("currency", r.getCurrency(), "date", r.getRateDate().toString(), "rate", r.getRate()), null);
    }

    /** Fetches today's ECB euro reference rates (only for organizations whose currency is EUR) and stores them, inverted to "1 unit = x EUR". */
    @PreAuthorize("hasAnyAuthority('ORG_MANAGE', 'BUDGET_MANAGE')")
    @Transactional
    public ImportResult importEcb() {
        UUID tid = TenantContext.requireTenantId();
        if (!"EUR".equals(org.currency(tid))) throw BusinessException.rule("ECB_NEEDS_EUR_BASE", "ECB reference rates are against the euro; enter rates by hand for another base currency");
        EcbRates.Daily daily;
        try {
            try (InputStream in = open(ecbUrl)) { daily = EcbRates.parse(in); }
        } catch (IllegalArgumentException e) {
            throw BusinessException.rule("ECB_UNREADABLE", "The ECB answered with something that is not a rates file");
        } catch (java.io.IOException e) {
            throw new BusinessException(HttpStatus.BAD_GATEWAY, "ECB_UNAVAILABLE", "The ECB reference rates could not be fetched; try again later or enter rates by hand");
        }
        List<String> done = new ArrayList<>();
        for (var e : daily.perEuro().entrySet()) {
            BigDecimal toEuro = BigDecimal.ONE.divide(e.getValue(), new MathContext(12, RoundingMode.HALF_UP)).setScale(8, RoundingMode.HALF_UP);
            if (toEuro.signum() <= 0) continue;
            upsert(tid, e.getKey(), daily.date(), toEuro, ExchangeRate.Source.ECB);
            done.add(e.getKey());
        }
        audit.record(tid, TenantContext.currentUserId(), "EXCHANGE_RATES_IMPORTED", "ExchangeRate", null, null,
                Map.of("source", "ECB", "date", daily.date().toString(), "currencies", done.size()));
        return new ImportResult(daily.date(), done.size(), done);
    }

    // ---------- for other modules ----------

    /** Amount in the base currency at the rate valid on {@code date}; empty when no rate is known. */
    @Transactional(readOnly = true)
    public Optional<BigDecimal> toBase(String currency, LocalDate date, BigDecimal amount) {
        UUID tid = TenantContext.requireTenantId();
        if (currency.equals(org.currency(tid))) return Optional.of(amount);
        return rates.findFirstByTenantIdAndCurrencyAndRateDateLessThanEqualOrderByRateDateDesc(tid, currency, date)
                .map(r -> amount.multiply(r.getRate()).setScale(2, RoundingMode.HALF_UP));
    }

    /** https: for the ECB; classpath: lets tests and offline installations use a stored file. */
    private static InputStream open(String url) throws java.io.IOException {
        if (url.startsWith("classpath:")) {
            InputStream in = ExchangeRateService.class.getResourceAsStream("/" + url.substring("classpath:".length()).replaceFirst("^/", ""));
            if (in == null) throw new java.io.FileNotFoundException(url);
            return in;
        }
        URLConnection c = URI.create(url).toURL().openConnection();
        c.setConnectTimeout(5000);
        c.setReadTimeout(10000);
        return c.getInputStream();
    }

    private ExchangeRate upsert(UUID tid, String currency, LocalDate date, BigDecimal rate, ExchangeRate.Source source) {
        Optional<ExchangeRate> existing = rates.findByTenantIdAndCurrencyAndRateDate(tid, currency, date);
        if (existing.isPresent()) { existing.get().update(rate, source); return existing.get(); }
        return rates.save(new ExchangeRate(tid, currency, date, rate, source));
    }

    private static RateView view(ExchangeRate r, String base) {
        return new RateView(r.getId(), r.getCurrency(), base, r.getRateDate(), r.getRate(), r.getSource(), r.getUpdatedAt());
    }
}
