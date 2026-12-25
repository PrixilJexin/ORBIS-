package com.orbis.integration;

import com.orbis.common.BusinessException;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Server-side request forgery protection for webhook targets: https only, no credentials in the URL, and the host
 * must not resolve to loopback, private, link-local (cloud metadata), carrier-grade NAT or multicast addresses.
 * The check runs when an endpoint is saved and again just before every delivery.
 */
@Component
public class UrlGuard {
    private final boolean allowPrivate;
    private final boolean allowHttp;

    public UrlGuard(@Value("${orbis.integrations.allow-private-targets:false}") boolean allowPrivate,
                    @Value("${orbis.integrations.allow-insecure-urls:false}") boolean allowHttp) {
        this.allowPrivate = allowPrivate;
        this.allowHttp = allowHttp;
    }

    public URI validate(String url) {
        URI uri;
        try {
            uri = URI.create(url.trim());
        } catch (IllegalArgumentException e) {
            throw BusinessException.rule("INVALID_URL", "The URL is not valid");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase();
        if (!scheme.equals("https") && !(allowHttp && scheme.equals("http"))) throw BusinessException.rule("INVALID_URL", "Only https URLs are allowed");
        if (uri.getHost() == null || uri.getHost().isBlank()) throw BusinessException.rule("INVALID_URL", "The URL needs a host name");
        if (uri.getUserInfo() != null) throw BusinessException.rule("INVALID_URL", "Credentials in the URL are not allowed");
        if (!allowPrivate) {
            try {
                for (InetAddress a : InetAddress.getAllByName(uri.getHost())) {
                    if (isInternal(a)) throw BusinessException.rule("URL_NOT_ALLOWED", "The URL points to an internal network address");
                }
            } catch (UnknownHostException e) {
                throw BusinessException.rule("URL_NOT_RESOLVABLE", "The host name cannot be resolved");
            }
        }
        return uri;
    }

    static boolean isInternal(InetAddress a) {
        if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress() || a.isSiteLocalAddress() || a.isMulticastAddress()) return true;
        byte[] b = a.getAddress();
        if (a instanceof Inet6Address) return (b[0] & 0xFE) == 0xFC; // unique local fc00::/7
        return (b[0] & 0xFF) == 100 && (b[1] & 0xC0) == 64; // 100.64.0.0/10
    }
}
