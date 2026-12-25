package com.orbis.procurement;

import com.orbis.storage.AttachmentOwner;
import com.orbis.storage.AttachmentTarget;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Supporting documents of a requisition: visible to whoever can see it, changeable by the requester only. */
@Component
class RequisitionAttachmentTarget implements AttachmentTarget {
    private final RequisitionService requisitions;

    RequisitionAttachmentTarget(RequisitionService requisitions) { this.requisitions = requisitions; }

    @Override public AttachmentOwner owner() { return AttachmentOwner.REQUISITION; }
    @Override public void requireRead(UUID id) { requisitions.requireVisible(id); }
    @Override public void requireWrite(UUID id) { requisitions.requireOwn(id); }
}
