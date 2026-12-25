package com.orbis.organization;

import com.orbis.common.BusinessException;
import com.orbis.organization.OrganizationDtos.OrganizationView;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Internal read API for other modules (no HTTP authorization: callers have already authorized the request). */
@Service
public class OrganizationSettings {
    private final OrganizationRepository orgs;

    public OrganizationSettings(OrganizationRepository orgs) { this.orgs = orgs; }

    @Transactional(readOnly = true)
    public OrganizationView profile(UUID tenantId) {
        return orgs.findById(tenantId).map(OrganizationView::of).orElseThrow(() -> BusinessException.notFound("Organization"));
    }

    public boolean segregationOfDuties(UUID tenantId) { return profile(tenantId).segregationOfDuties(); }

    public java.math.BigDecimal priceTolerancePercent(UUID tenantId) { return profile(tenantId).priceTolerancePercent(); }

    /** Name and account payments are made from. */
    public record Debtor(String name, String iban, String bic) {}

    public Debtor debtor(UUID tenantId) {
        var p = profile(tenantId);
        return new Debtor(p.legalName(), p.iban(), p.bic());
    }

    public boolean budgetBlocking(UUID tenantId) { return profile(tenantId).budgetBlocking(); }

    public String currency(UUID tenantId) { return profile(tenantId).currency(); }

    public boolean allowNegativeStock(UUID tenantId) { return profile(tenantId).allowNegativeStock(); }
}
