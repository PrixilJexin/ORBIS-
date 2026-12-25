package com.orbis.integration;

import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class IntegrationDtos {
    private IntegrationDtos() {}

    public record ApiKeyRequest(@NotBlank @Size(max = 100) String name, @NotEmpty @Size(max = 10) List<ApiScope> scopes, @Min(1) @Max(730) Integer expiresInDays) {}

    public record ApiKeyView(UUID id, String name, String keyPrefix, List<String> scopes, Instant expiresAt, Instant lastUsedAt, Instant revokedAt, boolean active, Instant createdAt) {}

    /** The full key is shown exactly once, at creation. */
    public record ApiKeyCreated(ApiKeyView key, String apiKey) {}

    public record WebhookRequest(@NotBlank @Size(max = 500) String url, @Size(max = 200) String description, @NotEmpty @Size(max = 30) List<@NotBlank String> events, Boolean active) {}

    public record WebhookView(UUID id, String url, String description, List<String> events, boolean active, Instant createdAt) {}

    /** The signing secret is shown exactly once, at creation or rotation. */
    public record WebhookCreated(WebhookView webhook, String secret) {}

    public record DeliveryView(UUID id, UUID endpointId, String event, String status, int attempts, Instant nextAttemptAt, Integer lastStatusCode, String lastError,
                               Instant deliveredAt, Instant createdAt) {}

    public record LogView(UUID id, String source, String reference, boolean success, Integer statusCode, String message, Integer durationMs, Instant createdAt) {}
}
