package com.orbis.integration;

import com.orbis.common.PageResponse;
import com.orbis.integration.IntegrationDtos.*;
import com.orbis.integration.SapAdapter.Preview;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

/** Management of integrations; restricted to organization owners (INTEGRATION_MANAGE). */
@RestController
@RequestMapping("/api/v1/integrations")
public class IntegrationController {
    private final ApiKeyService apiKeys;
    private final WebhookService webhooks;
    private final IntegrationLogService logs;
    private final SapAdapter sap;

    public IntegrationController(ApiKeyService apiKeys, WebhookService webhooks, IntegrationLogService logs, SapAdapter sap) {
        this.apiKeys = apiKeys;
        this.webhooks = webhooks;
        this.logs = logs;
        this.sap = sap;
    }

    @PostMapping("/api-keys") @ResponseStatus(HttpStatus.CREATED)
    ApiKeyCreated createKey(@Valid @RequestBody ApiKeyRequest r) { return apiKeys.create(r); }

    @GetMapping("/api-keys") List<ApiKeyView> keys() { return apiKeys.list(); }

    @DeleteMapping("/api-keys/{id}") ApiKeyView revoke(@PathVariable UUID id) { return apiKeys.revoke(id); }

    @GetMapping("/api-scopes") List<ApiScope> scopes() { return List.of(ApiScope.values()); }

    @PostMapping("/webhooks") @ResponseStatus(HttpStatus.CREATED)
    WebhookCreated createWebhook(@Valid @RequestBody WebhookRequest r) { return webhooks.create(r); }

    @GetMapping("/webhooks") List<WebhookView> webhooks() { return webhooks.list(); }

    @GetMapping("/webhook-events") List<String> events() { return webhooks.availableEvents(); }

    @PutMapping("/webhooks/{id}") WebhookView update(@PathVariable UUID id, @Valid @RequestBody WebhookRequest r) { return webhooks.update(id, r); }

    @DeleteMapping("/webhooks/{id}") @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable UUID id) { webhooks.delete(id); }

    @PostMapping("/webhooks/{id}/rotate-secret") WebhookCreated rotate(@PathVariable UUID id) { return webhooks.rotateSecret(id); }

    @PostMapping("/webhooks/{id}/test") @ResponseStatus(HttpStatus.ACCEPTED)
    DeliveryView test(@PathVariable UUID id) { return webhooks.sendTest(id); }

    @GetMapping("/webhooks/{id}/deliveries")
    PageResponse<DeliveryView> deliveries(@PathVariable UUID id, @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return PageResponse.of(webhooks.deliveries(id, page, size));
    }

    @PostMapping("/deliveries/{id}/retry") @ResponseStatus(HttpStatus.ACCEPTED)
    void retry(@PathVariable UUID id) { webhooks.retry(id); }

    @GetMapping("/logs")
    PageResponse<LogView> logs(@RequestParam(required = false) String source, @RequestParam(required = false) Boolean success,
                               @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
        return PageResponse.of(logs.list(source, success, page, size));
    }

    /** Body is optional: {"ids": [...]} selects records, otherwise the most recent ones are used. */
    @PostMapping("/sap/preview/{kind}")
    Preview sapPreview(@PathVariable String kind, @RequestBody(required = false) Map<String, List<UUID>> body) { return sap.preview(kind, body == null ? null : body.get("ids")); }
}
