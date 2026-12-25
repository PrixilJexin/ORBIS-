package com.orbis.identity;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Browser and address of the current request, recorded on sessions so people can recognise their devices. */
public record ClientInfo(String userAgent, String ipAddress) {
    public static ClientInfo current() {
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes a)) return new ClientInfo(null, null);
        HttpServletRequest r = a.getRequest();
        String ua = r.getHeader("User-Agent");
        // getRemoteAddr honours X-Forwarded-For only from trusted proxies (server.forward-headers-strategy)
        return new ClientInfo(ua == null ? null : ua.substring(0, Math.min(ua.length(), 500)), r.getRemoteAddr());
    }
}
