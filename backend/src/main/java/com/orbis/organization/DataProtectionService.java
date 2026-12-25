package com.orbis.organization;

import com.orbis.audit.AuditService;
import com.orbis.common.BusinessException;
import com.orbis.common.Tokens;
import com.orbis.identity.AppUser;
import com.orbis.identity.AppUserRepository;
import com.orbis.identity.AuthDtos.UserView;
import com.orbis.identity.Role;
import com.orbis.identity.SessionService;
import com.orbis.identity.UserStatus;
import com.orbis.mail.Mailer;
import com.orbis.storage.FileStorage;
import com.orbis.tenancy.TenantContext;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Deleting an organization and erasing a person.
 * <p>
 * Deletion: the owner confirms with their password and the organization's name. Access ends at once (every session,
 * API key, webhook and escalation stops because they all require an ACTIVE organization). After the grace period the
 * purge job removes every row and every stored document of the organization; until then a platform admin can restore it.
 * <p>
 * Erasure: a disabled user's name and e-mail are replaced by placeholders, their sessions, tokens and notifications
 * are removed and their e-mail address is scrubbed from the audit trail. Orders, invoices and approvals they handled
 * stay, now pointing at "Former user …".
 */
@Service
public class DataProtectionService {
    private static final Logger log = LoggerFactory.getLogger(DataProtectionService.class);

    /** Children before parents. Tables keyed only by user (roles, sessions, tokens, recovery codes) go with app_user (ON DELETE CASCADE). */
    static final List<String> PURGE_ORDER = List.of(
            "webhook_delivery", "webhook_endpoint", "api_key", "integration_log", "notification", "attachment", "idempotency_record",
            "exchange_rate", "budget", "payment_run_item", "payment_run", "credit_note_line", "credit_note", "invoice_exception", "invoice_line", "invoice", "goods_receipt_line", "goods_receipt",
            "stock_movement", "stock_level", "approval_task", "workflow_instance", "workflow_definition", "status_history",
            "requisition_comment", "requisition_line", "po_line", "purchase_order", "purchase_requisition", "product", "warehouse",
            "supplier", "document_sequence", "invitation", "audit_log", "app_user");

    private final OrganizationRepository orgs;
    private final AppUserRepository users;
    private final PasswordEncoder encoder;
    private final SessionService sessions;
    private final AuditService audit;
    private final Mailer mailer;
    private final JdbcTemplate jdbc;
    private final FileStorage storage;
    private final TransactionTemplate tx;
    private final Duration grace;

    public DataProtectionService(OrganizationRepository orgs, AppUserRepository users, PasswordEncoder encoder, SessionService sessions, AuditService audit,
                                 Mailer mailer, JdbcTemplate jdbc, FileStorage storage, PlatformTransactionManager txm,
                                 @Value("${orbis.deletion.grace:P30D}") Duration grace) {
        this.orgs = orgs;
        this.users = users;
        this.encoder = encoder;
        this.sessions = sessions;
        this.audit = audit;
        this.mailer = mailer;
        this.jdbc = jdbc;
        this.storage = storage;
        this.tx = new TransactionTemplate(txm);
        this.grace = grace;
    }

    // ---------- deleting the organization ----------

    @PreAuthorize("hasAuthority('ORG_DELETE')")
    @Transactional
    public Instant requestDeletion(String password, String confirmName) {
        UUID tid = TenantContext.requireTenantId();
        AppUser me = users.findById(TenantContext.currentUserId()).orElseThrow();
        Organization o = orgs.findById(tid).orElseThrow();
        if (!encoder.matches(password, me.getPasswordHash())) throw new BusinessException(HttpStatus.FORBIDDEN, "WRONG_PASSWORD", "The password is not correct");
        if (confirmName == null || !confirmName.trim().equalsIgnoreCase(o.getLegalName().trim())) {
            throw BusinessException.rule("NAME_MISMATCH", "Type the organization's name exactly as shown to confirm");
        }
        Instant purgeAfter = Instant.now().plus(grace);
        o.scheduleDeletion(purgeAfter);
        List<AppUser> members = users.findByTenantId(tid, org.springframework.data.domain.Pageable.unpaged()).getContent();
        members.forEach(u -> sessions.endAll(u.getId()));
        audit.record(tid, me.getId(), "ORGANIZATION_DELETION_REQUESTED", "Organization", tid, Map.of("status", "ACTIVE"),
                Map.of("status", "DELETION_PENDING", "purgeAfter", purgeAfter.toString()));
        String when = purgeAfter.toString().substring(0, 10);
        members.stream().filter(u -> u.getRoles().contains(Role.ORG_OWNER) && u.getStatus() == UserStatus.ACTIVE).forEach(u ->
                mailer.send(u.getEmail(), "Your ORBIS organization will be deleted",
                        "Hello " + u.getFullName() + ",\n\n" + me.getFullName() + " deleted the organization \"" + o.getLegalName() + "\" in ORBIS. Nobody can sign in to it any more.\n\n"
                                + "All of its data and documents will be permanently erased on " + when + ". If this was a mistake, contact ORBIS support before then to restore it.\n"));
        log.info("Organization {} scheduled for purge after {}", tid, purgeAfter);
        return purgeAfter;
    }

    /** Platform admin: undo a deletion during the grace period. */
    @PreAuthorize("hasAuthority('PLATFORM_MANAGE')")
    @Transactional
    public OrganizationDtos.OrganizationView restore(UUID id) {
        Organization o = orgs.findById(id).orElseThrow(() -> BusinessException.notFound("Organization"));
        if (o.getStatus() != OrganizationStatus.DELETION_PENDING) throw BusinessException.conflict("NOT_PENDING_DELETION", "The organization is not scheduled for deletion");
        o.cancelDeletion();
        audit.record(o.getId(), TenantContext.currentUserId(), "ORGANIZATION_RESTORED", "Organization", o.getId(), Map.of("status", "DELETION_PENDING"), Map.of("status", "ACTIVE"));
        return OrganizationDtos.OrganizationView.of(o);
    }

    @Scheduled(initialDelayString = "${orbis.deletion.initial-delay-ms:300000}", fixedDelayString = "${orbis.deletion.interval-ms:3600000}")
    void scheduledPurge() {
        try {
            int n = purgeDue();
            if (n > 0) log.info("Purged {} deleted organization(s)", n);
        } catch (RuntimeException e) {
            log.error("Organization purge run failed", e);
        }
    }

    /** Purges every organization whose grace period is over. Each one in its own transaction. */
    public int purgeDue() {
        List<UUID> due = jdbc.queryForList("SELECT id FROM organization WHERE status = 'DELETION_PENDING' AND purge_after < now() ORDER BY purge_after", UUID.class);
        int n = 0;
        for (UUID tid : due) {
            try { purge(tid); n++; } catch (RuntimeException e) { log.error("Purge of organization {} failed; will retry", tid, e); }
        }
        return n;
    }

    private void purge(UUID tid) {
        List<String> keys = jdbc.queryForList("SELECT storage_key FROM attachment WHERE tenant_id = ?", String.class, tid);
        String name = jdbc.queryForObject("SELECT legal_name FROM organization WHERE id = ?", String.class, tid);
        Map<String, Integer> removed = new java.util.LinkedHashMap<>();
        tx.executeWithoutResult(s -> {
            // still pending? a restore may have happened since the list was read
            String status = jdbc.queryForObject("SELECT status FROM organization WHERE id = ? FOR UPDATE", String.class, tid);
            if (!"DELETION_PENDING".equals(status)) return;
            jdbc.queryForObject("SELECT set_config('orbis.purge_tenant', ?, true)", String.class, tid.toString());   // transaction-local
            for (String table : PURGE_ORDER) {
                removed.put(table, jdbc.update("DELETE FROM " + table + " WHERE tenant_id = ?", tid));
            }
            jdbc.update("DELETE FROM organization WHERE id = ?", tid);
            // a platform-level record without personal data: the organization's own audit log is gone with it
            audit.record(null, null, "ORGANIZATION_PURGED", "Organization", tid, null,
                    Map.of("rows", removed.values().stream().mapToInt(Integer::intValue).sum(), "documents", keys.size(), "nameLength", name == null ? 0 : name.length()));
        });
        if (removed.isEmpty()) return;
        // documents last: once the rows are gone nothing points at them; a failure here only leaves orphaned objects
        for (String key : keys) {
            try { storage.delete(key); } catch (RuntimeException e) { log.warn("Purge of organization {}: object {} could not be deleted: {}", tid, key, e.toString()); }
        }
    }

    // ---------- erasing a person ----------

    @PreAuthorize("hasAuthority('USER_ERASE')")
    @Transactional
    public UserView eraseUser(UUID userId) {
        UUID tid = TenantContext.requireTenantId();
        AppUser u = users.findByIdAndTenantId(userId, tid).orElseThrow(() -> BusinessException.notFound("User"));
        if (u.getId().equals(TenantContext.currentUserId())) throw BusinessException.rule("SELF_ERASURE", "You cannot erase your own account");
        if (u.getErasedAt() != null) throw BusinessException.conflict("ALREADY_ERASED", "This person's data was already erased");
        if (u.getStatus() != UserStatus.DISABLED) throw BusinessException.rule("USER_NOT_DISABLED", "Disable the user before erasing their personal data");
        String email = u.getEmail();
        String fullName = u.getFullName();
        sessions.endAll(u.getId());
        u.erase(encoder.encode(Tokens.random()));
        users.flush();
        jdbc.update("DELETE FROM notification WHERE tenant_id = ? AND user_id = ?", tid, u.getId());
        jdbc.update("DELETE FROM user_token WHERE user_id = ?", u.getId());
        jdbc.update("DELETE FROM mfa_recovery_code WHERE user_id = ?", u.getId());
        jdbc.update("DELETE FROM idempotency_record WHERE user_id = ?", u.getId());
        jdbc.update("UPDATE invitation SET email = ? WHERE tenant_id = ? AND lower(email) = lower(?)", u.getEmail(), tid, email);
        // the audit trail keeps what happened and who (by id), but no longer the person's e-mail address or name
        jdbc.queryForObject("SELECT set_config('orbis.erase_tenant', ?, true)", String.class, tid.toString());   // transaction-local
        for (String col : List.of("previous_values", "new_values")) {
            jdbc.update("UPDATE audit_log SET " + col + " = replace(" + col + ", ?, '[erased]') WHERE tenant_id = ? AND position(? in " + col + ") > 0", email, tid, email);
            if (fullName.length() >= 3) {
                jdbc.update("UPDATE audit_log SET " + col + " = replace(" + col + ", ?, '[erased]') WHERE tenant_id = ? AND position(? in " + col + ") > 0", fullName, tid, fullName);
            }
        }
        audit.record(tid, TenantContext.currentUserId(), "USER_ERASED", "AppUser", u.getId(), null, Map.of("user", u.getId().toString()));
        return UserView.of(u);
    }
}
