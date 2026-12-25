package com.orbis.security;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Resolves a raw API key to the organization and permissions it grants (implemented by the integration module). */
public interface ApiKeyAuthenticator {
    record Authenticated(UUID keyId, UUID tenantId, String name, Set<String> permissions) {}

    Optional<Authenticated> authenticate(String rawKey);
}
