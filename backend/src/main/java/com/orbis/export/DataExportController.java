package com.orbis.export;

import com.orbis.common.BusinessException;
import com.orbis.security.RateLimit;
import com.orbis.security.RateLimiters;
import com.orbis.tenancy.TenantContext;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class DataExportController {
    private final DataExportService exports;
    /** An export reads the whole organization; a few per minute is plenty. */
    private final RateLimit limiter;

    public DataExportController(DataExportService exports, RateLimiters limiters) {
        this.exports = exports;
        this.limiter = limiters.perMinute("org-export", 3);
    }

    @GetMapping("/api/v1/organization/export")
    void export(@RequestParam(defaultValue = "true") boolean documents, HttpServletResponse res) throws IOException {
        String name = exports.fileName();   // checks the permission before anything is written
        if (!limiter.tryAcquire(TenantContext.requireTenantId().toString())) {
            throw new BusinessException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "Too many exports, try again in a minute");
        }
        res.setContentType("application/zip");
        res.setHeader(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + name + "\"");
        res.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        exports.export(res.getOutputStream(), documents);
    }
}
