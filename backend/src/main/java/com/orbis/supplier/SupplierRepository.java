package com.orbis.supplier;

import com.orbis.tenancy.TenantRepository;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SupplierRepository extends TenantRepository<Supplier> {
    Optional<Supplier> findByIdAndTenantId(UUID id, UUID tenantId);
    List<Supplier> findByTenantIdAndIdIn(UUID tenantId, Collection<UUID> ids);
    boolean existsByTenantIdAndCodeIgnoreCase(UUID tenantId, String code);

    @Query("""
        select s from Supplier s where s.tenantId = :tenantId
          and (:q = '' or lower(s.legalName) like :q escape '!' or lower(coalesce(s.tradingName,'')) like :q escape '!' or lower(s.code) like :q escape '!')
          and (:status = '' or cast(s.status as string) = :status)
          and (:category = '' or s.category = :category)""")
    Page<Supplier> search(@Param("tenantId") UUID tenantId, @Param("q") String q, @Param("status") String status,
                          @Param("category") String category, Pageable pageable);

    @Modifying
    @Query("delete from Supplier s where s.id = :id and s.tenantId = :tenantId")
    int deleteScoped(@Param("id") UUID id, @Param("tenantId") UUID tenantId);
}
