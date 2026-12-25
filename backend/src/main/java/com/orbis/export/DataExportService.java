package com.orbis.export;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.orbis.audit.AuditService;
import com.orbis.storage.FileStorage;
import com.orbis.tenancy.TenantContext;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A complete copy of one organization's data as a ZIP: one JSON file per table (an array of rows, column names as in
 * the database), the uploaded documents, and a manifest. Read in one repeatable-read transaction, so all files show
 * the same moment. Credentials never leave: password hashes, two-step secrets, API key hashes, webhook secrets and
 * invitation tokens are removed, and session, token and recovery-code tables are not exported at all.
 */
@Service
public class DataExportService {
    private static final Logger log = LoggerFactory.getLogger(DataExportService.class);
    public static final int FORMAT_VERSION = 1;

    /** Table -> SELECT returning one jsonb per row for tenant ?. Order is the order of files in the archive. */
    static final Map<String, String> EXPORTED = new LinkedHashMap<>();
    /** Tables holding tenant data that are deliberately left out, with the reason (checked by a test against the schema). */
    public static final Map<String, String> EXCLUDED = Map.of(
            "idempotency_record", "cached responses kept for 24 hours for retries",
            "document_sequence", "internal number counters",
            "refresh_token", "credentials",
            "user_session", "sign-in sessions",
            "user_token", "credentials (reset and verification links)",
            "mfa_recovery_code", "credentials");

    static {
        EXPORTED.put("organization", "SELECT to_jsonb(t) FROM organization t WHERE t.id = ?");
        EXPORTED.put("app_user", """
            SELECT to_jsonb(t) - 'password_hash' - 'mfa_secret_enc' - 'mfa_pending_secret_enc' - 'mfa_last_step'
                   || jsonb_build_object('roles', (SELECT coalesce(jsonb_agg(r.role ORDER BY r.role), '[]'::jsonb) FROM user_role r WHERE r.user_id = t.id))
            FROM app_user t WHERE t.tenant_id = ? ORDER BY t.created_at""");
        EXPORTED.put("invitation", "SELECT to_jsonb(t) - 'token_hash' FROM invitation t WHERE t.tenant_id = ? ORDER BY t.created_at");
        for (String table : List.of("supplier", "product", "warehouse", "purchase_requisition", "requisition_line", "requisition_comment",
                "purchase_order", "po_line", "workflow_definition")) {
            EXPORTED.put(table, plain(table));
        }
        EXPORTED.put("workflow_step_def", """
            SELECT to_jsonb(t) FROM workflow_step_def t JOIN workflow_definition d ON d.id = t.definition_id WHERE d.tenant_id = ? ORDER BY t.definition_id, t.step_no""");
        for (String table : List.of("workflow_instance", "approval_task", "stock_level", "stock_movement", "goods_receipt", "goods_receipt_line",
                "invoice", "invoice_line", "invoice_exception", "credit_note", "credit_note_line", "payment_run", "payment_run_item", "budget", "exchange_rate", "attachment", "status_history",
                "notification", "integration_log", "webhook_delivery", "audit_log")) {
            EXPORTED.put(table, plain(table));
        }
        EXPORTED.put("api_key", "SELECT to_jsonb(t) - 'key_hash' FROM api_key t WHERE t.tenant_id = ?");
        EXPORTED.put("webhook_endpoint", "SELECT to_jsonb(t) - 'secret_encrypted' FROM webhook_endpoint t WHERE t.tenant_id = ?");
    }

    public static Set<String> exportedTables() { return Collections.unmodifiableSet(EXPORTED.keySet()); }

    private static String plain(String table) { return "SELECT to_jsonb(t) FROM " + table + " t WHERE t.tenant_id = ?"; }

    private final JdbcTemplate jdbc;
    private final TransactionTemplate snapshot;
    private final FileStorage storage;
    private final AuditService audit;
    private final ObjectMapper mapper;

    public DataExportService(JdbcTemplate jdbc, PlatformTransactionManager tx, FileStorage storage, AuditService audit, ObjectMapper mapper) {
        // a private template: the fetch size streams rows instead of loading whole tables, without touching the shared bean
        this.jdbc = new JdbcTemplate(java.util.Objects.requireNonNull(jdbc.getDataSource()));
        this.jdbc.setFetchSize(500);
        this.storage = storage;
        this.audit = audit;
        this.mapper = mapper;
        this.snapshot = new TransactionTemplate(tx);
        snapshot.setReadOnly(true);
        snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    /** Name of the archive for the caller's organization. */
    @PreAuthorize("hasAuthority('DATA_EXPORT')")
    public String fileName() {
        return "orbis-export-" + TenantContext.requireTenantId().toString().substring(0, 8) + "-" + java.time.LocalDate.now(java.time.ZoneOffset.UTC) + ".zip";
    }

    /** Writes the archive to {@code out}. The caller's organization only; owners only. */
    @PreAuthorize("hasAuthority('DATA_EXPORT')")
    public void export(OutputStream out, boolean includeDocuments) {
        UUID tid = TenantContext.requireTenantId();
        UUID me = TenantContext.currentUserId();
        Map<String, Long> counts = snapshot.execute(status -> write(out, tid, me, includeDocuments));
        audit.record(tid, me, "ORGANIZATION_EXPORTED", "Organization", tid, null, Map.of("tables", counts.size(), "documents", includeDocuments,
                "rows", counts.values().stream().mapToLong(Long::longValue).sum()));
    }

    private Map<String, Long> write(OutputStream out, UUID tid, UUID me, boolean includeDocuments) {
        Map<String, Long> counts = new LinkedHashMap<>();
        List<String> missing = new ArrayList<>();
        try {
            ZipOutputStream zip = new ZipOutputStream(out, StandardCharsets.UTF_8);
            for (var e : EXPORTED.entrySet()) {
                zip.putNextEntry(new ZipEntry("data/" + e.getKey() + ".json"));
                long[] n = {0};
                zip.write('[');
                jdbc.query(e.getValue(), rs -> {
                    try {
                        zip.write(n[0]++ == 0 ? "\n".getBytes(StandardCharsets.UTF_8) : ",\n".getBytes(StandardCharsets.UTF_8));
                        zip.write(rs.getString(1).getBytes(StandardCharsets.UTF_8));
                    } catch (IOException ex) { throw new UncheckedIOException(ex); }
                }, tid);
                zip.write("\n]\n".getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
                counts.put(e.getKey(), n[0]);
            }
            int documents = 0;
            if (includeDocuments) {
                List<Map<String, Object>> files = jdbc.queryForList("SELECT id, filename, storage_key FROM attachment WHERE tenant_id = ? ORDER BY created_at", tid);
                for (Map<String, Object> f : files) {
                    byte[] data;
                    try {
                        data = storage.get((String) f.get("storage_key"));
                    } catch (RuntimeException ex) {
                        log.warn("Export of tenant {}: document {} could not be read: {}", tid, f.get("id"), ex.toString());
                        missing.add(f.get("id").toString());
                        continue;
                    }
                    zip.putNextEntry(new ZipEntry("documents/" + f.get("id") + "/" + safeName((String) f.get("filename"))));
                    zip.write(data);
                    zip.closeEntry();
                    documents++;
                }
            }
            Map<String, Object> manifest = new LinkedHashMap<>();
            manifest.put("format", "orbis-organization-export");
            manifest.put("formatVersion", FORMAT_VERSION);
            manifest.put("organizationId", tid);
            manifest.put("exportedAt", Instant.now().toString());
            manifest.put("exportedBy", me);
            manifest.put("rows", counts);
            manifest.put("documents", includeDocuments ? documents : "not included");
            if (!missing.isEmpty()) manifest.put("documentsNotReadable", missing);
            manifest.put("notes", List.of(
                    "data/<table>.json: one JSON array per table; field names are the database column names; amounts are exact decimals.",
                    "documents/<attachment id>/<file name>: the uploaded files; data/attachment.json describes them (owner, sha256).",
                    "Left out on purpose: password hashes, two-step sign-in secrets, API key hashes, webhook secrets, invitation and session tokens."));
            zip.putNextEntry(new ZipEntry("manifest.json"));
            zip.write(mapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(manifest));
            zip.closeEntry();
            zip.finish();
            zip.flush();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return counts;
    }

    /** Keeps the archive path flat and portable whatever the uploader called the file. */
    static String safeName(String name) {
        String s = name == null ? "file" : name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").replaceAll("^\\.+", "_");
        return s.isBlank() ? "file" : s.substring(0, Math.min(s.length(), 150));
    }
}
