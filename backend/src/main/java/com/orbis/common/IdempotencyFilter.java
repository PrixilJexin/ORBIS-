package com.orbis.common;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.orbis.tenancy.OrbisPrincipal;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingResponseWrapper;

/**
 * Stripe-style {@code Idempotency-Key} for signed-in users. On a POST, PUT, PATCH or DELETE carrying the header the
 * first response is stored for 24 hours; a retry with the same key and the same request gets that response again
 * (header {@code Idempotent-Replayed: true}) without the action running twice. The same key with a different request
 * answers 422, and a retry while the first request is still running answers 409. Keys belong to the user who sent
 * them. Responses that say nothing about the business result (401, 403, 429, 5xx) are not kept, so they can be retried.
 * <p>
 * The fingerprint is method, path, query and body. Multipart uploads are fingerprinted by method, path, query, media
 * type and length only, because their body must reach the multipart parser untouched.
 */
public class IdempotencyFilter extends OncePerRequestFilter {
    public static final String HEADER = "Idempotency-Key";
    public static final String REPLAYED = "Idempotent-Replayed";
    private static final Set<String> METHODS = Set.of("POST", "PUT", "PATCH", "DELETE");
    private static final Pattern VALID_KEY = Pattern.compile("[\\x21-\\x7E]{1,255}");
    private static final int MAX_BODY = 2 * 1024 * 1024;
    private static final int MAX_STORED_RESPONSE = 1024 * 1024;

    private final IdempotencyStore store;
    private final ObjectMapper mapper;

    public IdempotencyFilter(IdempotencyStore store, ObjectMapper mapper) {
        this.store = store;
        this.mapper = mapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest req) {
        return req.getHeader(HEADER) == null || !METHODS.contains(req.getMethod()) || !req.getRequestURI().startsWith("/api/v1/")
                || req.getRequestURI().startsWith("/api/v1/auth/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain) throws ServletException, IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof OrbisPrincipal p)) { chain.doFilter(req, res); return; }
        String key = req.getHeader(HEADER).trim();
        if (!VALID_KEY.matcher(key).matches()) {
            error(res, HttpStatus.BAD_REQUEST, "INVALID_IDEMPOTENCY_KEY", "Idempotency-Key must be 1 to 255 visible ASCII characters");
            return;
        }
        HttpServletRequest request = req;
        MessageDigest digest = sha256();
        String path = req.getRequestURI() + (req.getQueryString() == null ? "" : "?" + req.getQueryString());
        digest.update((req.getMethod() + " " + path + "\n").getBytes(StandardCharsets.UTF_8));
        String contentType = req.getContentType();
        if (contentType != null && contentType.toLowerCase().startsWith("multipart/")) {
            digest.update(("multipart " + req.getContentLengthLong()).getBytes(StandardCharsets.UTF_8));
        } else {
            byte[] body = req.getInputStream().readNBytes(MAX_BODY + 1);
            if (body.length > MAX_BODY) {
                error(res, HttpStatus.PAYLOAD_TOO_LARGE, "PAYLOAD_TOO_LARGE", "The request body is too large");
                return;
            }
            digest.update(body);
            request = new CachedBodyRequest(req, body);
        }
        String hash = HexFormat.of().formatHex(digest.digest());

        IdempotencyStore.Claim claim = store.claim(p.userId(), p.tenantId(), key, hash, req.getMethod(), path.length() > 1000 ? path.substring(0, 1000) : path);
        switch (claim.outcome()) {
            case MISMATCH -> error(res, HttpStatus.UNPROCESSABLE_ENTITY, "IDEMPOTENCY_KEY_REUSED", "This Idempotency-Key was already used for a different request");
            case IN_PROGRESS -> error(res, HttpStatus.CONFLICT, "IDEMPOTENCY_REQUEST_IN_PROGRESS", "A request with this Idempotency-Key is still being processed; retry shortly");
            case REPLAY -> replay(res, claim.stored());
            case RESERVED -> execute(request, res, chain, p.userId(), key);
        }
    }

    private void execute(HttpServletRequest req, HttpServletResponse res, FilterChain chain, UUID userId, String key) throws ServletException, IOException {
        ContentCachingResponseWrapper wrapped = new ContentCachingResponseWrapper(res);
        boolean done = false;
        try {
            chain.doFilter(req, wrapped);
            int status = wrapped.getStatus();
            byte[] body = wrapped.getContentAsByteArray();
            if (status >= 500 || status == 401 || status == 403 || status == 429 || body.length > MAX_STORED_RESPONSE) {
                store.release(userId, key);
            } else {
                store.complete(userId, key, status, wrapped.getContentType(), body);
            }
            done = true;
        } finally {
            if (!done) store.release(userId, key);
            wrapped.copyBodyToResponse();
        }
    }

    private static void replay(HttpServletResponse res, IdempotencyStore.Stored s) throws IOException {
        res.setStatus(s.responseStatus());
        res.setHeader(REPLAYED, "true");
        if (s.contentType() != null) res.setContentType(s.contentType());
        byte[] body = s.body() == null ? new byte[0] : s.body();
        res.setContentLength(body.length);
        res.getOutputStream().write(body);
    }

    private void error(HttpServletResponse res, HttpStatus s, String code, String title) throws IOException {
        res.setStatus(s.value());
        res.setContentType(MediaType.APPLICATION_JSON_VALUE);
        mapper.writeValue(res.getOutputStream(), new ApiError("orbis/" + code.toLowerCase(), title, s.value(), code, MDC.get(CorrelationIdFilter.MDC_KEY), null));
    }

    private static MessageDigest sha256() {
        try { return MessageDigest.getInstance("SHA-256"); } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    /** Serves a body that was already read for fingerprinting. */
    private static final class CachedBodyRequest extends HttpServletRequestWrapper {
        private final byte[] body;

        CachedBodyRequest(HttpServletRequest req, byte[] body) {
            super(req);
            this.body = body;
        }

        @Override
        public ServletInputStream getInputStream() {
            ByteArrayInputStream in = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override public int read() { return in.read(); }
                @Override public int read(byte[] b, int off, int len) { return in.read(b, off, len); }
                @Override public boolean isFinished() { return in.available() == 0; }
                @Override public boolean isReady() { return true; }
                @Override public void setReadListener(ReadListener l) { throw new UnsupportedOperationException(); }
            };
        }

        @Override
        public BufferedReader getReader() {
            String enc = getCharacterEncoding();
            return new BufferedReader(new InputStreamReader(getInputStream(), enc == null ? StandardCharsets.UTF_8 : java.nio.charset.Charset.forName(enc)));
        }

        @Override public int getContentLength() { return body.length; }
        @Override public long getContentLengthLong() { return body.length; }
    }
}
