package com.orbis.invoice;

import com.orbis.tenancy.TenantRepository;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface CreditNoteRepository extends TenantRepository<CreditNote> {
    Optional<CreditNote> findByIdAndTenantId(UUID id, UUID tenantId);

    List<CreditNote> findByTenantIdAndInvoiceIdOrderByCreatedAtAsc(UUID tenantId, UUID invoiceId);

    boolean existsByTenantIdAndSupplierIdAndSupplierCreditKeyAndStatusNotAndIdNot(UUID tenantId, UUID supplierId, String key, CreditNoteStatus status, UUID id);

    @Query("""
        select c from CreditNote c where c.tenantId = :tenantId
          and (:status = '' or cast(c.status as string) = :status)
          and (:supplier = '' or cast(c.supplierId as string) = :supplier)
          and (:invoice = '' or cast(c.invoiceId as string) = :invoice)
          and (:q = '' or lower(c.number) like :q escape '!' or lower(c.supplierCreditNumber) like :q escape '!')""")
    Page<CreditNote> search(@Param("tenantId") UUID tenantId, @Param("status") String status, @Param("supplier") String supplier,
                            @Param("invoice") String invoice, @Param("q") String q, Pageable pageable);

    /** Net amount (before tax) already credited per invoice line by other credit notes that count (in approval, approved or settled). */
    @Query("""
        select l.invoiceLineId, coalesce(sum(l.lineSubtotal), 0), coalesce(sum(l.quantity), 0) from CreditNoteLine l join l.creditNote c
        where c.tenantId = :tenantId and c.id <> :self and c.invoiceId = :invoiceId and c.status in :statuses
        group by l.invoiceLineId""")
    List<Object[]> creditedByOthers(@Param("tenantId") UUID tenantId, @Param("invoiceId") UUID invoiceId, @Param("self") UUID self,
                                    @Param("statuses") Collection<CreditNoteStatus> statuses);

    @Query("""
        select coalesce(sum(c.grandTotal), 0) from CreditNote c
        where c.tenantId = :tenantId and c.invoiceId = :invoiceId and c.status in (com.orbis.invoice.CreditNoteStatus.APPROVED, com.orbis.invoice.CreditNoteStatus.SETTLED)""")
    java.math.BigDecimal approvedTotal(@Param("tenantId") UUID tenantId, @Param("invoiceId") UUID invoiceId);
}
