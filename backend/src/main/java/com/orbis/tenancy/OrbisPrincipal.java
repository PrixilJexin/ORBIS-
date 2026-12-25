package com.orbis.tenancy;

import com.orbis.identity.Role;
import java.util.Set;
import java.util.UUID;

/** Authenticated identity. tenantId is null only for platform administrators. */
/** sessionId: the signed-in device of a user session; null for API keys. */
public record OrbisPrincipal(UUID userId, UUID tenantId, String email, Set<Role> roles, UUID sessionId) {}
