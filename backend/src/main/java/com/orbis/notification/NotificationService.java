package com.orbis.notification;

import com.orbis.common.BusinessException;
import com.orbis.identity.Role;
import com.orbis.identity.UserDirectory;
import com.orbis.mail.Mailer;
import com.orbis.tenancy.TenantContext;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * In-app notifications, mirrored by e-mail for users who have not opted out. Producers (workflow, inventory, invoices, the escalation job) call the notify methods with an
 * explicit tenant; readers only ever see their own notifications.
 */
@Service
public class NotificationService {
    public record NotificationView(UUID id, String type, String title, String message, String entityType, UUID entityId, boolean read, Instant createdAt) {}

    private final NotificationRepository notifications;
    private final UserDirectory users;
    private final Mailer mailer;

    public NotificationService(NotificationRepository notifications, UserDirectory users, Mailer mailer) {
        this.notifications = notifications;
        this.users = users;
        this.mailer = mailer;
    }

    // ---------- producer API (no HTTP authorization: callers have authorized their own use case) ----------

    @Transactional
    public void notifyUser(UUID tenantId, UUID userId, String type, String title, String message, String entityType, UUID entityId) {
        if (userId == null) return;
        notifications.save(new Notification(tenantId, userId, type, clip(title, 200), clip(message, 1000), entityType, entityId));
        users.mailTarget(tenantId, userId).ifPresent(t -> mailer.send(t.email(), "[ORBIS] " + clip(title, 150),
                "Hello " + t.fullName() + ",\n\n" + message + "\n\nOpen ORBIS: " + mailer.link("/notifications")
                        + "\n\nYou receive this because e-mail notifications are on for your account; you can switch them off under Settings."));
    }

    @Transactional
    public void notifyUsers(UUID tenantId, Collection<UUID> userIds, String type, String title, String message, String entityType, UUID entityId) {
        userIds.stream().distinct().forEach(u -> notifyUser(tenantId, u, type, title, message, entityType, entityId));
    }

    /** Notifies every active user that holds the role. */
    @Transactional
    public void notifyRole(UUID tenantId, Role role, String type, String title, String message, String entityType, UUID entityId) {
        notifyUsers(tenantId, users.activeUserIdsWithRole(tenantId, role), type, title, message, entityType, entityId);
    }

    // ---------- reader API ----------

    @Transactional(readOnly = true)
    public Page<NotificationView> mine(boolean unreadOnly, Pageable pageable) {
        return notifications.mine(TenantContext.requireTenantId(), TenantContext.currentUserId(), unreadOnly, pageable).map(NotificationService::view);
    }

    @Transactional(readOnly = true)
    public long unreadCount() {
        return notifications.countByTenantIdAndUserIdAndReadAtIsNull(TenantContext.requireTenantId(), TenantContext.currentUserId());
    }

    @Transactional
    public NotificationView markRead(UUID id) {
        Notification n = notifications.findByIdAndTenantIdAndUserId(id, TenantContext.requireTenantId(), TenantContext.currentUserId())
                .orElseThrow(() -> BusinessException.notFound("Notification"));
        n.markRead();
        return view(n);
    }

    @Transactional
    public int markAllRead() {
        return notifications.markAllRead(TenantContext.requireTenantId(), TenantContext.currentUserId());
    }

    private static NotificationView view(Notification n) {
        return new NotificationView(n.getId(), n.getType(), n.getTitle(), n.getMessage(), n.getEntityType(), n.getEntityId(), n.getReadAt() != null, n.getCreatedAt());
    }

    private static String clip(String s, int max) { return s.length() <= max ? s : s.substring(0, max - 1) + "…"; }
}
