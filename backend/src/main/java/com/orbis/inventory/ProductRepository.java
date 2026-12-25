package com.orbis.inventory;

import com.orbis.tenancy.TenantRepository;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProductRepository extends TenantRepository<Product> {
    Optional<Product> findByIdAndTenantId(UUID id, UUID tenantId);
    Optional<Product> findByTenantIdAndSkuIgnoreCase(UUID tenantId, String sku);
    Optional<Product> findByTenantIdAndBarcode(UUID tenantId, String barcode);
    List<Product> findByTenantIdAndIdIn(UUID tenantId, Collection<UUID> ids);

    @Query("""
        select p from Product p where p.tenantId = :tenantId
          and (:q = '' or lower(p.sku) like :q escape '!' or lower(p.name) like :q escape '!' or lower(coalesce(p.barcode,'')) like :q escape '!')
          and (:category = '' or p.category = :category)
          and (:status = '' or cast(p.status as string) = :status)""")
    Page<Product> search(@Param("tenantId") UUID tenantId, @Param("q") String q, @Param("category") String category,
                         @Param("status") String status, Pageable pageable);
}
