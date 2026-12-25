package com.orbis.payment;

import com.orbis.tenancy.TenantRepository;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface PaymentRunRepository extends TenantRepository<PaymentRun> {
    Optional<PaymentRun> findByIdAndTenantId(UUID id, UUID tenantId);

    @Query("""
        select r from PaymentRun r where r.tenantId = :tenantId and (:status = '' or cast(r.status as string) = :status)""")
    Page<PaymentRun> search(@Param("tenantId") UUID tenantId, @Param("status") String status, Pageable pageable);

    /** Invoices already in a run that is not cancelled, with that run's number. */
    @Query("""
        select i.invoiceId, r.number from PaymentRunItem i join i.run r
        where r.tenantId = :tenantId and i.active = true and i.invoiceId in :invoiceIds""")
    List<Object[]> activeRunsOf(@Param("tenantId") UUID tenantId, @Param("invoiceIds") Collection<UUID> invoiceIds);
}
