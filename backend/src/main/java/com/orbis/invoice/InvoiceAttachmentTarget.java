package com.orbis.invoice;

import com.orbis.identity.Permission;
import com.orbis.storage.AttachmentOwner;
import com.orbis.storage.AttachmentTarget;
import com.orbis.tenancy.TenantContext;
import java.util.UUID;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

/** The scanned supplier invoice and supporting documents. */
@Component
class InvoiceAttachmentTarget implements AttachmentTarget {
    private final InvoiceService invoices;

    InvoiceAttachmentTarget(InvoiceService invoices) { this.invoices = invoices; }

    @Override public AttachmentOwner owner() { return AttachmentOwner.INVOICE; }

    @Override public void requireRead(UUID id) {
        if (!TenantContext.has(Permission.INVOICE_READ)) throw new AccessDeniedException("INVOICE_READ required");
        invoices.requireExists(id);
    }

    @Override public void requireWrite(UUID id) {
        if (!TenantContext.has(Permission.INVOICE_WRITE)) throw new AccessDeniedException("INVOICE_WRITE required");
        invoices.requireExists(id);
    }
}
