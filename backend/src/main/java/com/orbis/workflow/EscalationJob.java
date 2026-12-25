package com.orbis.workflow;

import com.orbis.audit.AuditService;
import com.orbis.identity.Role;
import com.orbis.notification.NotificationService;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Finds approval steps that have been waiting past their deadline and escalates each exactly once: the organization
 * owners and the submitter are notified. The claim (setting escalated_at) is one atomic UPDATE, so several
 * application instances can run this job without duplicating notifications.
 */
@Component
public class EscalationJob {
    private static final Logger log = LoggerFactory.getLogger(EscalationJob.class);
    private final JdbcTemplate jdbc;
    private final NotificationService notifications;
    private final AuditService audit;

    public EscalationJob(JdbcTemplate jdbc, NotificationService notifications, AuditService audit) {
        this.jdbc = jdbc;
        this.notifications = notifications;
        this.audit = audit;
    }

    @Scheduled(initialDelayString = "${orbis.escalation.initial-delay-ms:60000}", fixedDelayString = "${orbis.escalation.interval-ms:900000}")
    void scheduled() {
        try {
            int n = escalateOverdue();
            if (n > 0) log.info("Escalated {} overdue approval step(s)", n);
        } catch (RuntimeException e) {
            log.error("Approval escalation run failed", e);
        }
    }

    @Transactional
    public int escalateOverdue() {
        List<Map<String, Object>> claimed = jdbc.queryForList("""
            UPDATE approval_task SET escalated_at = now()
            WHERE status = 'PENDING' AND due_at < now() AND escalated_at IS NULL
              AND tenant_id IN (SELECT id FROM organization WHERE status = 'ACTIVE')
            RETURNING id, tenant_id, instance_id, role, step_no""");
        for (Map<String, Object> t : claimed) {
            UUID tenant = (UUID) t.get("tenant_id");
            Map<String, Object> inst = jdbc.queryForMap("SELECT entity_type, entity_id, entity_ref, submitter_id FROM workflow_instance WHERE id = ? AND tenant_id = ?",
                    t.get("instance_id"), tenant);
            String ref = (String) inst.get("entity_ref");
            String type = (String) inst.get("entity_type");
            UUID entityId = (UUID) inst.get("entity_id");
            String title = "Overdue approval: " + ref;
            String msg = type + " " + ref + " has been waiting for the " + t.get("role") + " approval (step " + t.get("step_no") + ") longer than its deadline.";
            notifications.notifyRole(tenant, Role.ORG_OWNER, "APPROVAL_ESCALATED", title, msg, type, entityId);
            notifications.notifyUser(tenant, (UUID) inst.get("submitter_id"), "APPROVAL_ESCALATED", title, msg, type, entityId);
            audit.record(tenant, null, "APPROVAL_ESCALATED", type, entityId, null, Map.of("ref", ref, "step", t.get("step_no"), "role", String.valueOf(t.get("role"))));
        }
        return claimed.size();
    }
}
