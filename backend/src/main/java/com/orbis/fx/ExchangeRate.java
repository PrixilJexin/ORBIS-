package com.orbis.fx;

import com.orbis.tenancy.TenantOwnedEntity;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** One unit of {@code currency} is worth {@code rate} units of the organization's base currency, from {@code rateDate} on. */
@Entity
@Table(name = "exchange_rate")
public class ExchangeRate extends TenantOwnedEntity {
    public enum Source { MANUAL, ECB }

    @JdbcTypeCode(SqlTypes.CHAR) @Column(nullable = false, length = 3) private String currency;
    @Column(name = "rate_date", nullable = false) private LocalDate rateDate;
    @Column(nullable = false) private BigDecimal rate;
    @Enumerated(EnumType.STRING) @Column(nullable = false) private Source source;

    protected ExchangeRate() {}

    ExchangeRate(UUID tenantId, String currency, LocalDate rateDate, BigDecimal rate, Source source) {
        super(tenantId);
        this.currency = currency;
        this.rateDate = rateDate;
        this.rate = rate;
        this.source = source;
    }

    void update(BigDecimal rate, Source source) { this.rate = rate; this.source = source; }

    public String getCurrency() { return currency; }
    public LocalDate getRateDate() { return rateDate; }
    public BigDecimal getRate() { return rate; }
    public Source getSource() { return source; }
}
