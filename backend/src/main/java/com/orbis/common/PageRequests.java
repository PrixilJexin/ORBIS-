package com.orbis.common;

import java.util.Set;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

public final class PageRequests {
    private PageRequests() {}

    /** Whitelisted sorting: unknown sort fields are rejected instead of reaching the query layer. */
    public static PageRequest of(int page, int size, String sort, String dir, Set<String> allowed, String defaultSort) {
        String field = sort == null || sort.isBlank() ? defaultSort : sort;
        if (!allowed.contains(field)) throw BusinessException.rule("INVALID_SORT", "Cannot sort by " + field);
        Sort.Direction d = "asc".equalsIgnoreCase(dir) ? Sort.Direction.ASC : Sort.Direction.DESC;
        return PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100), Sort.by(d, field).and(Sort.by("id")));
    }

    public static String like(String q) {
        if (q == null || q.isBlank()) return "";
        return "%" + q.trim().toLowerCase().replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
    }
}
