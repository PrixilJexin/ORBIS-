package com.orbis.storage;

import com.orbis.audit.AuditService;
import com.orbis.common.BusinessException;
import com.orbis.identity.UserDirectory;
import com.orbis.tenancy.TenantContext;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
public class AttachmentService {
    public static final int MAX_PER_RECORD = 20;

    public record AttachmentView(UUID id, AttachmentOwner ownerType, UUID ownerId, String filename, String contentType, long sizeBytes, String sha256,
                                 UUID uploadedBy, String uploadedByName, Instant createdAt) {}

    public record Download(String filename, String contentType, byte[] data) {}

    private final AttachmentRepository attachments;
    private final FileStorage storage;
    private final Map<AttachmentOwner, AttachmentTarget> targets = new EnumMap<>(AttachmentOwner.class);
    private final UserDirectory users;
    private final AuditService audit;
    private final long maxBytes;
    private final MalwareScanner scanner;
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(AttachmentService.class);

    public AttachmentService(AttachmentRepository attachments, FileStorage storage, List<AttachmentTarget> targetBeans, UserDirectory users,
                             AuditService audit, @Value("${orbis.storage.max-file-bytes}") long maxBytes, MalwareScanner scanner) {
        this.scanner = scanner;
        this.attachments = attachments;
        this.storage = storage;
        targetBeans.forEach(t -> targets.put(t.owner(), t));
        this.users = users;
        this.audit = audit;
        this.maxBytes = maxBytes;
    }

    @Transactional
    public AttachmentView upload(AttachmentOwner owner, UUID ownerId, String originalName, byte[] data) {
        UUID tid = TenantContext.requireTenantId();
        target(owner).requireWrite(ownerId);
        if (data == null || data.length == 0) throw BusinessException.rule("EMPTY_FILE", "The file is empty");
        if (data.length > maxBytes) throw new BusinessException(org.springframework.http.HttpStatus.PAYLOAD_TOO_LARGE, "FILE_TOO_LARGE", "Files may be at most " + maxBytes / (1024 * 1024) + " MB");
        // Scan before anything else looks at the bytes, so every upload is scanned and attempts are logged whatever the file type.
        String signature = scanner.scan(data);
        if (signature != null) {
            log.warn("Upload rejected: malware '{}' in '{}' (tenant {}, user {})", signature, originalName, tid, TenantContext.currentUserId());
            throw BusinessException.rule("MALWARE_DETECTED", "The file was rejected because it contains malware (" + signature + ")");
        }
        String type = detectType(data);
        if (type == null) throw BusinessException.rule("UNSUPPORTED_FILE_TYPE", "Only PDF, PNG and JPEG files are accepted");
        if (attachments.countByTenantIdAndOwnerTypeAndOwnerId(tid, owner, ownerId) >= MAX_PER_RECORD) {
            throw BusinessException.rule("TOO_MANY_ATTACHMENTS", "At most " + MAX_PER_RECORD + " documents can be attached to one record");
        }
        String key = tid + "/" + UUID.randomUUID();
        storage.put(key, data, type);
        // If the database transaction rolls back, do not leave the object behind.
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCompletion(int status) { if (status != STATUS_COMMITTED) storage.delete(key); }
        });
        Attachment a = attachments.save(new Attachment(tid, owner, ownerId, sanitize(originalName, type), type, data.length, sha256(data), key, TenantContext.currentUserId()));
        audit.record(tid, TenantContext.currentUserId(), "ATTACHMENT_UPLOADED", "Attachment", a.getId(), null,
                Map.of("ownerType", owner.name(), "ownerId", ownerId.toString(), "filename", a.getFilename(), "size", a.getSizeBytes()));
        return views(tid, List.of(a)).get(0);
    }

    @Transactional(readOnly = true)
    public List<AttachmentView> list(AttachmentOwner owner, UUID ownerId) {
        UUID tid = TenantContext.requireTenantId();
        target(owner).requireRead(ownerId);
        return views(tid, attachments.findByTenantIdAndOwnerTypeAndOwnerIdOrderByCreatedAtAsc(tid, owner, ownerId));
    }

    @Transactional(readOnly = true)
    public Download download(UUID id) {
        Attachment a = load(id);
        target(a.getOwnerType()).requireRead(a.getOwnerId());
        return new Download(a.getFilename(), a.getContentType(), storage.get(a.getStorageKey()));
    }

    @Transactional
    public void delete(UUID id) {
        Attachment a = load(id);
        target(a.getOwnerType()).requireWrite(a.getOwnerId());
        attachments.deleteByIdAndTenantId(a.getId(), a.getTenantId());
        audit.record(a.getTenantId(), TenantContext.currentUserId(), "ATTACHMENT_DELETED", "Attachment", a.getId(),
                Map.of("ownerType", a.getOwnerType().name(), "filename", a.getFilename()), null);
        String key = a.getStorageKey();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() { storage.delete(key); }
        });
    }

    // ---------- helpers ----------

    private Attachment load(UUID id) {
        return attachments.findByIdAndTenantId(id, TenantContext.requireTenantId()).orElseThrow(() -> BusinessException.notFound("Attachment"));
    }

    private AttachmentTarget target(AttachmentOwner owner) {
        AttachmentTarget t = targets.get(owner);
        if (t == null) throw BusinessException.rule("UNSUPPORTED_OWNER", "Documents cannot be attached to " + owner);
        return t;
    }

    private List<AttachmentView> views(UUID tid, List<Attachment> list) {
        Map<UUID, String> names = users.names(tid, list.stream().map(Attachment::getUploadedBy).collect(Collectors.toSet()));
        return list.stream().map(a -> new AttachmentView(a.getId(), a.getOwnerType(), a.getOwnerId(), a.getFilename(), a.getContentType(), a.getSizeBytes(),
                a.getSha256(), a.getUploadedBy(), names.get(a.getUploadedBy()), a.getCreatedAt())).toList();
    }

    /** The content type comes from the file's own bytes, never from the client-supplied header or extension. */
    static String detectType(byte[] d) {
        if (d.length >= 5 && d[0] == '%' && d[1] == 'P' && d[2] == 'D' && d[3] == 'F' && d[4] == '-') return "application/pdf";
        if (d.length >= 8 && (d[0] & 0xFF) == 0x89 && d[1] == 'P' && d[2] == 'N' && d[3] == 'G' && d[4] == 0x0D && d[5] == 0x0A && d[6] == 0x1A && d[7] == 0x0A) return "image/png";
        if (d.length >= 3 && (d[0] & 0xFF) == 0xFF && (d[1] & 0xFF) == 0xD8 && (d[2] & 0xFF) == 0xFF) return "image/jpeg";
        return null;
    }

    /** Keeps only the last path segment and harmless characters; the file is never stored under this name. */
    static String sanitize(String original, String type) {
        String n = original == null ? "" : original;
        n = n.substring(Math.max(n.lastIndexOf('/'), n.lastIndexOf('\\')) + 1);
        n = n.replaceAll("[^\\p{L}\\p{N} ._()\\-]", "_").trim();
        while (n.startsWith(".")) n = n.substring(1);
        if (n.length() > 150) n = n.substring(n.length() - 150);
        if (n.isBlank()) n = "document";
        String ext = switch (type) { case "application/pdf" -> ".pdf"; case "image/png" -> ".png"; default -> ".jpg"; };
        String lower = n.toLowerCase();
        boolean hasExt = type.equals("image/jpeg") ? lower.endsWith(".jpg") || lower.endsWith(".jpeg") : lower.endsWith(ext);
        return hasExt ? n : n + ext;
    }

    private static String sha256(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
