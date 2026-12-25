package com.orbis.identity;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Tenant-scoped user lookups for other modules. */
@Service
public class UserDirectory {
    public record UserRef(UUID id, String fullName, Set<Role> roles, UserStatus status) {}

    public record MailTarget(String email, String fullName) {}

    private final AppUserRepository users;

    public UserDirectory(AppUserRepository users) { this.users = users; }

    @Transactional(readOnly = true)
    public Optional<UserRef> find(UUID tenantId, UUID userId) {
        return users.findByIdAndTenantId(userId, tenantId).map(u -> new UserRef(u.getId(), u.getFullName(), Set.copyOf(u.getRoles()), u.getStatus()));
    }

    /** Address for notification e-mails; empty when the user is inactive or opted out. */
    @Transactional(readOnly = true)
    public Optional<MailTarget> mailTarget(UUID tenantId, UUID userId) {
        return users.findByIdAndTenantId(userId, tenantId).filter(u -> u.getStatus() == UserStatus.ACTIVE && u.isNotifyEmail())
                .map(u -> new MailTarget(u.getEmail(), u.getFullName()));
    }

    @Transactional(readOnly = true)
    public java.util.List<UUID> activeUserIdsWithRole(UUID tenantId, Role role) { return users.activeIdsWithRole(tenantId, role); }

    @Transactional(readOnly = true)
    public Map<UUID, String> names(UUID tenantId, Collection<UUID> ids) {
        Map<UUID, String> out = new HashMap<>();
        if (!ids.isEmpty()) users.findByTenantIdAndIdIn(tenantId, ids).forEach(u -> out.put(u.getId(), u.getFullName()));
        return out;
    }
}
