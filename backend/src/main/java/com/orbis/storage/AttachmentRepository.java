package com.orbis.storage;

import com.orbis.tenancy.TenantRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

interface AttachmentRepository extends TenantRepository<Attachment> {
    Optional<Attachment> findByIdAndTenantId(UUID id, UUID tenantId);

    List<Attachment> findByTenantIdAndOwnerTypeAndOwnerIdOrderByCreatedAtAsc(UUID tenantId, AttachmentOwner ownerType, UUID ownerId);

    void deleteByIdAndTenantId(UUID id, UUID tenantId);

    long countByTenantIdAndOwnerTypeAndOwnerId(UUID tenantId, AttachmentOwner ownerType, UUID ownerId);
}
