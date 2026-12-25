package com.orbis.audit;

import com.orbis.audit.AuditQueryService.AuditEntry;
import com.orbis.audit.AuditQueryService.Filter;
import com.orbis.common.PageResponse;
import java.time.Instant;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/audit-logs")
public class AuditController {
    private final AuditQueryService service;

    public AuditController(AuditQueryService service) { this.service = service; }

    @GetMapping
    PageResponse<AuditEntry> search(@RequestParam(required = false) String entityType, @RequestParam(required = false) String entityId,
                                    @RequestParam(required = false) UUID userId, @RequestParam(required = false) String action,
                                    @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
                                    @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
                                    @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
        return PageResponse.of(service.search(new Filter(entityType, entityId, userId, action, from, to), page, size));
    }
}
