package com.orbis.invoice;

import com.orbis.tenancy.TenantRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

interface InvoiceExceptionRepository extends TenantRepository<InvoiceException> {
    List<InvoiceException> findByTenantIdAndInvoiceIdOrderByCreatedAtAsc(UUID tenantId, UUID invoiceId);

    Optional<InvoiceException> findByIdAndTenantIdAndInvoiceId(UUID id, UUID tenantId, UUID invoiceId);

    long countByTenantIdAndInvoiceIdAndStatus(UUID tenantId, UUID invoiceId, ExceptionStatus status);

    void deleteByTenantIdAndInvoiceId(UUID tenantId, UUID invoiceId);

    void flush();
}
