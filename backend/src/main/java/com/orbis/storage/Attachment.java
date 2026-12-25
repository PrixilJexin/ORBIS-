package com.orbis.storage;

import com.orbis.tenancy.TenantOwnedEntity;
import jakarta.persistence.*;
import java.util.UUID;

@Entity
@Table(name = "attachment")
public class Attachment extends TenantOwnedEntity {
    @Enumerated(EnumType.STRING) @Column(name = "owner_type", nullable = false) private AttachmentOwner ownerType;
    @Column(name = "owner_id", nullable = false) private UUID ownerId;
    @Column(nullable = false) private String filename;
    @Column(name = "content_type", nullable = false) private String contentType;
    @Column(name = "size_bytes", nullable = false) private long sizeBytes;
    @Column(nullable = false, length = 64) private String sha256;
    @Column(name = "storage_key", nullable = false, updatable = false) private String storageKey;
    @Column(name = "uploaded_by", nullable = false) private UUID uploadedBy;

    protected Attachment() {}

    Attachment(UUID tenantId, AttachmentOwner ownerType, UUID ownerId, String filename, String contentType, long sizeBytes, String sha256, String storageKey, UUID uploadedBy) {
        super(tenantId);
        this.ownerType = ownerType;
        this.ownerId = ownerId;
        this.filename = filename;
        this.contentType = contentType;
        this.sizeBytes = sizeBytes;
        this.sha256 = sha256;
        this.storageKey = storageKey;
        this.uploadedBy = uploadedBy;
    }

    public AttachmentOwner getOwnerType() { return ownerType; }
    public UUID getOwnerId() { return ownerId; }
    public String getFilename() { return filename; }
    public String getContentType() { return contentType; }
    public long getSizeBytes() { return sizeBytes; }
    public String getSha256() { return sha256; }
    public String getStorageKey() { return storageKey; }
    public UUID getUploadedBy() { return uploadedBy; }
}
