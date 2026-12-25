package com.orbis.invoice;

import com.orbis.tenancy.TenantRepository;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface InvoiceRepository extends TenantRepository<Invoice> {
    Optional<Invoice> findByIdAndTenantId(UUID id, UUID tenantId);

    /** Serializes credit-note checks against one invoice. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from Invoice i where i.id = :id and i.tenantId = :tenantId")
    Optional<Invoice> lockByIdAndTenantId(@Param("id") UUID id, @Param("tenantId") UUID tenantId);

    List<Invoice> findByTenantIdAndStatusOrderByDueDateAscNumberAsc(UUID tenantId, InvoiceStatus status);

    boolean existsByTenantIdAndSupplierIdAndSupplierInvoiceKeyAndStatusNotAndIdNot(UUID tenantId, UUID supplierId, String key, InvoiceStatus status, UUID id);

    @Query("""
        select i from Invoice i where i.tenantId = :tenantId
          and (:status = '' or cast(i.status as string) = :status)
          and (:supplier = '' or cast(i.supplierId as string) = :supplier)
          and (:po = '' or cast(i.purchaseOrderId as string) = :po)
          and (:q = '' or lower(i.number) like :q escape '!' or lower(i.supplierInvoiceNumber) like :q escape '!')""")
    Page<Invoice> search(@Param("tenantId") UUID tenantId, @Param("status") String status, @Param("supplier") String supplier,
                         @Param("po") String po, @Param("q") String q, Pageable pageable);

    /** Quantity already claimed per PO line by other invoices that passed matching (in approval, approved or paid). Drafts reserve nothing. */
    @Query("""
        select l.poLineId, coalesce(sum(l.quantity), 0) from InvoiceLine l join l.invoice i
        where i.tenantId = :tenantId and i.id <> :self and i.status in (com.orbis.invoice.InvoiceStatus.PENDING_APPROVAL, com.orbis.invoice.InvoiceStatus.APPROVED, com.orbis.invoice.InvoiceStatus.PAID) and l.poLineId in :poLineIds
        group by l.poLineId""")
    List<Object[]> invoicedByOthers(@Param("tenantId") UUID tenantId, @Param("self") UUID self, @Param("poLineIds") Collection<UUID> poLineIds);
}
