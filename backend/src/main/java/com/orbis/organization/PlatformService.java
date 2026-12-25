package com.orbis.organization;

import com.orbis.audit.AuditService;
import com.orbis.common.BusinessException;
import com.orbis.organization.OrganizationDtos.OrganizationView;
import com.orbis.tenancy.TenantContext;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Platform-level operations. Deliberately limited to organization lifecycle: no access to tenant business data. */
@Service
public class PlatformService {
    private final OrganizationRepository orgs;
    private final AuditService audit;

    public PlatformService(OrganizationRepository orgs, AuditService audit) {
        this.orgs = orgs;
        this.audit = audit;
    }

    @PreAuthorize("hasAuthority('PLATFORM_MANAGE')")
    @Transactional(readOnly = true)
    public Page<OrganizationView> list(Pageable p) {
        return orgs.findAll(p).map(OrganizationView::of);
    }

    @PreAuthorize("hasAuthority('PLATFORM_MANAGE')")
    @Transactional
    public OrganizationView setStatus(UUID id, OrganizationStatus status) {
        Organization o = orgs.findById(id).orElseThrow(() -> BusinessException.notFound("Organization"));
        OrganizationStatus old = o.getStatus();
        if (old == OrganizationStatus.DELETION_PENDING) throw BusinessException.conflict("DELETION_PENDING", "The organization is scheduled for deletion; restore it instead");
        o.setStatus(status);
        audit.record(o.getId(), TenantContext.currentUserId(), "ORGANIZATION_" + status, "Organization", o.getId(),
                Map.of("status", old.name()), Map.of("status", status.name()));
        return OrganizationView.of(o);
    }
}
