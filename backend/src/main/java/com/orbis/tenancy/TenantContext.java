package com.orbis.tenancy;

import com.orbis.common.BusinessException;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * Resolves tenant and user strictly from the authenticated principal. There is deliberately no
 * way to set a tenant from request data. Background jobs must use {@link #runAs}.
 */
public final class TenantContext {
    private static final ThreadLocal<UUID> OVERRIDE = new ThreadLocal<>();

    private TenantContext() {}

    public static OrbisPrincipal principal() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        if (a != null && a.getPrincipal() instanceof OrbisPrincipal p) return p;
        throw new BusinessException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Authentication required");
    }

    public static UUID requireTenantId() {
        UUID o = OVERRIDE.get();
        if (o != null) return o;
        UUID t = principal().tenantId();
        if (t == null) throw new BusinessException(HttpStatus.FORBIDDEN, "TENANT_REQUIRED", "Operation requires an organization user");
        return t;
    }

    public static boolean has(com.orbis.identity.Permission permission) {
        return com.orbis.identity.RolePermissions.of(principal().roles()).contains(permission);
    }

    public static UUID currentUserId() { return principal().userId(); }

    /** For scheduled/async work: runs the task bound to an explicit tenant and always clears it. */
    public static void runAs(UUID tenantId, Runnable task) {
        UUID previous = OVERRIDE.get();
        OVERRIDE.set(tenantId);
        try { task.run(); } finally {
            if (previous == null) OVERRIDE.remove(); else OVERRIDE.set(previous);
        }
    }
}
