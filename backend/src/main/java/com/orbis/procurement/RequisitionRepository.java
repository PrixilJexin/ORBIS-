package com.orbis.procurement;

import com.orbis.tenancy.TenantRepository;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RequisitionRepository extends TenantRepository<PurchaseRequisition> {
    Optional<PurchaseRequisition> findByIdAndTenantId(UUID id, UUID tenantId);

    @Query("""
        select r from PurchaseRequisition r where r.tenantId = :tenantId
          and (:status = '' or cast(r.status as string) = :status)
          and (:q = '' or lower(r.number) like :q escape '!' or lower(r.department) like :q escape '!')""")
    Page<PurchaseRequisition> search(@Param("tenantId") UUID tenantId, @Param("status") String status, @Param("q") String q, Pageable pageable);

    @Query("""
        select r from PurchaseRequisition r where r.tenantId = :tenantId and r.requesterId = :requesterId
          and (:status = '' or cast(r.status as string) = :status)
          and (:q = '' or lower(r.number) like :q escape '!' or lower(r.department) like :q escape '!')""")
    Page<PurchaseRequisition> searchOwn(@Param("tenantId") UUID tenantId, @Param("requesterId") UUID requesterId,
                                        @Param("status") String status, @Param("q") String q, Pageable pageable);
}
