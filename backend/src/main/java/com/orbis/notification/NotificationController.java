package com.orbis.notification;

import com.orbis.common.PageRequests;
import com.orbis.common.PageResponse;
import com.orbis.notification.NotificationService.NotificationView;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/notifications")
public class NotificationController {
    private final NotificationService service;

    public NotificationController(NotificationService service) { this.service = service; }

    @GetMapping
    PageResponse<NotificationView> list(@RequestParam(defaultValue = "false") boolean unreadOnly, @RequestParam(defaultValue = "0") int page,
                                        @RequestParam(defaultValue = "20") int size) {
        return PageResponse.of(service.mine(unreadOnly, PageRequests.of(page, size, "createdAt", "desc", Set.of("createdAt"), "createdAt")));
    }

    @GetMapping("/unread-count") Map<String, Long> unread() { return Map.of("count", service.unreadCount()); }

    @PostMapping("/{id}/read") NotificationView read(@PathVariable UUID id) { return service.markRead(id); }

    @PostMapping("/read-all") Map<String, Integer> readAll() { return Map.of("updated", service.markAllRead()); }
}
