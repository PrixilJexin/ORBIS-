package com.orbis.receiving;

import com.orbis.identity.Permission;
import com.orbis.storage.AttachmentOwner;
import com.orbis.storage.AttachmentTarget;
import com.orbis.tenancy.TenantContext;
import java.util.UUID;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

/** Delivery documents (delivery notes, photos of damage) attached to a goods receipt. */
@Component
class ReceiptAttachmentTarget implements AttachmentTarget {
    private final GoodsReceiptService receipts;

    ReceiptAttachmentTarget(GoodsReceiptService receipts) { this.receipts = receipts; }

    @Override public AttachmentOwner owner() { return AttachmentOwner.GOODS_RECEIPT; }

    @Override public void requireRead(UUID id) {
        if (!TenantContext.has(Permission.GOODS_READ)) throw new AccessDeniedException("GOODS_READ required");
        receipts.requireExists(id);
    }

    @Override public void requireWrite(UUID id) {
        if (!TenantContext.has(Permission.GOODS_RECEIVE)) throw new AccessDeniedException("GOODS_RECEIVE required");
        receipts.requireExists(id);
    }
}
