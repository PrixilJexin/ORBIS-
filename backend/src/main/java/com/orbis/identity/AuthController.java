package com.orbis.identity;

import com.orbis.common.BusinessException;
import com.orbis.identity.AuthDtos.*;
import com.orbis.security.RateLimit;
import com.orbis.security.RateLimiters;
import com.orbis.tenancy.TenantContext;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {
    static final String COOKIE = "orbis_refresh";
    static final String CSRF_HEADER = "X-Requested-With";

    private final AuthService auth;
    private final AccountService accounts;
    private final MfaService mfa;
    private final RateLimit forgotLimiter;
    private final boolean secureCookie;
    private final SessionService sessions;
    private final Duration refreshTtl;
    private final RateLimit limiter;
    /** Refresh tokens are 256-bit random, so guessing is not a concern; the limit only bounds abuse and is higher so shared office IPs keep working. */
    private final RateLimit refreshLimiter;
    /** Slows password guessing against one account even when the attempts come from many addresses. */
    private final RateLimit accountLimiter;

    public AuthController(AuthService auth, AccountService accounts, MfaService mfa, SessionService sessions,
                          @Value("${orbis.cookie-secure:true}") boolean secureCookie,
                          @Value("${orbis.refresh-ttl-days:14}") long refreshDays,
                          @Value("${orbis.rate-limit.auth-per-minute:20}") int perMinute,
                          @Value("${orbis.rate-limit.refresh-per-minute:240}") int refreshPerMinute,
                          @Value("${orbis.rate-limit.login-per-account-per-minute:10}") int accountPerMinute, RateLimiters limiters) {
        this.auth = auth;
        this.accounts = accounts;
        this.mfa = mfa;
        this.sessions = sessions;
        this.forgotLimiter = limiters.perMinute("forgot-password", 3);
        this.secureCookie = secureCookie;
        this.refreshTtl = Duration.ofDays(refreshDays);
        this.limiter = limiters.perMinute("auth", perMinute);
        this.refreshLimiter = limiters.perMinute("refresh", refreshPerMinute);
        this.accountLimiter = limiters.perMinute("login-account", accountPerMinute);
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    ResponseEntity<TokenResponse> register(@Valid @RequestBody RegisterRequest r, HttpServletRequest req) {
        throttle(req);
        return respond(auth.register(r), HttpStatus.CREATED);
    }

    @PostMapping("/login")
    ResponseEntity<?> login(@Valid @RequestBody LoginRequest r, HttpServletRequest req) {
        throttle(req);
        if (!accountLimiter.tryAcquire(r.email().trim().toLowerCase(java.util.Locale.ROOT))) throw new BusinessException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "Too many sign-in attempts for this account, try again in a minute");
        LoginResult result = auth.login(r.email(), r.password());
        if (result.challenge() != null) return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").body(result.challenge());
        return respond(result.session(), HttpStatus.OK);
    }

    @PostMapping("/login/mfa")
    ResponseEntity<TokenResponse> loginMfa(@Valid @RequestBody MfaLoginRequest r, HttpServletRequest req) {
        throttle(req);
        return respond(auth.completeMfaLogin(r.challenge(), r.code()), HttpStatus.OK);
    }

    @PostMapping("/mfa/setup")
    ResponseEntity<MfaService.Setup> mfaSetup() {
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").body(mfa.setup(TenantContext.currentUserId()));
    }

    @PostMapping("/mfa/enable")
    ResponseEntity<MfaService.RecoveryCodes> mfaEnable(@Valid @RequestBody MfaCodeRequest r, HttpServletRequest req) {
        throttle(req);
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").body(mfa.enable(TenantContext.currentUserId(), r.code()));
    }

    @PostMapping("/mfa/disable")
    ResponseEntity<Void> mfaDisable(@Valid @RequestBody MfaDisableRequest r, HttpServletRequest req) {
        throttle(req);
        mfa.disable(TenantContext.currentUserId(), r.password(), r.code());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/mfa/recovery-codes")
    ResponseEntity<MfaService.RecoveryCodes> mfaRecoveryCodes(@Valid @RequestBody MfaCodeRequest r, HttpServletRequest req) {
        throttle(req);
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").body(mfa.regenerateRecoveryCodes(TenantContext.currentUserId(), r.code()));
    }

    @GetMapping("/mfa")
    java.util.Map<String, Object> mfaStatus() {
        return java.util.Map.of("remainingRecoveryCodes", mfa.remainingRecoveryCodes(TenantContext.currentUserId()));
    }

    @PostMapping("/accept-invitation")
    ResponseEntity<TokenResponse> accept(@Valid @RequestBody AcceptInvitationRequest r, HttpServletRequest req) {
        throttle(req);
        return respond(auth.acceptInvitation(r), HttpStatus.CREATED);
    }

    /** Always 202, whether or not the address has an account. Limited per client address and per target address. */
    @PostMapping("/forgot-password")
    ResponseEntity<Void> forgotPassword(@Valid @RequestBody ForgotPasswordRequest r, HttpServletRequest req) {
        throttle(req);
        if (forgotLimiter.tryAcquire(r.email().trim().toLowerCase(java.util.Locale.ROOT))) accounts.requestPasswordReset(r.email());
        return ResponseEntity.accepted().build();
    }

    @PostMapping("/reset-password")
    ResponseEntity<Void> resetPassword(@Valid @RequestBody ResetPasswordRequest r, HttpServletRequest req) {
        throttle(req);
        accounts.resetPassword(r.token(), r.password());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/verify-email")
    ResponseEntity<Void> verifyEmail(@Valid @RequestBody VerifyEmailRequest r, HttpServletRequest req) {
        throttle(req);
        accounts.verifyEmail(r.token());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/resend-verification")
    ResponseEntity<Void> resendVerification(HttpServletRequest req) {
        throttle(req);
        accounts.resendVerification(TenantContext.currentUserId());
        return ResponseEntity.accepted().build();
    }

    @PostMapping("/change-password")
    ResponseEntity<Void> changePassword(@Valid @RequestBody ChangePasswordRequest r, HttpServletRequest req) {
        throttle(req);
        accounts.changePassword(TenantContext.currentUserId(), TenantContext.principal().sessionId(), r.currentPassword(), r.newPassword());
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/me/preferences")
    UserView preferences(@Valid @RequestBody PreferencesRequest r) {
        return accounts.setEmailNotifications(TenantContext.currentUserId(), r.emailNotifications());
    }

    @PostMapping("/refresh")
    ResponseEntity<TokenResponse> refresh(HttpServletRequest req) {
        if (!refreshLimiter.tryAcquire(req.getRemoteAddr())) throw new BusinessException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "Too many requests, try again later");
        requireCsrfHeader(req);
        String raw = cookie(req);
        if (raw == null) throw new BusinessException(HttpStatus.UNAUTHORIZED, "INVALID_REFRESH_TOKEN", "Session expired, please sign in again");
        return respond(auth.refresh(raw), HttpStatus.OK);
    }

    @PostMapping("/logout")
    ResponseEntity<Void> logout(HttpServletRequest req) {
        requireCsrfHeader(req);
        auth.logout(cookie(req));
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO).toString()).build();
    }

    // ---------- signed-in devices ----------

    @GetMapping("/sessions")
    java.util.List<SessionService.SessionView> sessions() { return sessions.mine(); }

    /** Signs a device out. Ending the current one also clears this browser's refresh cookie. */
    @DeleteMapping("/sessions/{id}")
    ResponseEntity<Void> endSession(@PathVariable java.util.UUID id) {
        boolean current = id.equals(TenantContext.principal().sessionId());
        sessions.endMine(id);
        var res = ResponseEntity.noContent();
        if (current) res.header(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO).toString());
        return res.build();
    }

    @PostMapping("/sessions/revoke-others")
    java.util.Map<String, Integer> endOtherSessions() { return java.util.Map.of("revoked", sessions.endMyOthers()); }

    @GetMapping("/me")
    UserView me() {
        return auth.me(TenantContext.currentUserId());
    }

    private ResponseEntity<TokenResponse> respond(Session s, HttpStatus status) {
        return ResponseEntity.status(status)
                .header(HttpHeaders.SET_COOKIE, cookie(s.refreshToken(), refreshTtl).toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(s.response());
    }

    private ResponseCookie cookie(String value, Duration maxAge) {
        return ResponseCookie.from(COOKIE, value).httpOnly(true).secure(secureCookie).sameSite("Strict")
                .path("/api/v1/auth").maxAge(maxAge).build();
    }

    private static String cookie(HttpServletRequest req) {
        if (req.getCookies() == null) return null;
        for (Cookie c : req.getCookies()) if (COOKIE.equals(c.getName())) return c.getValue();
        return null;
    }

    /** Custom header cannot be sent cross-site without a CORS preflight, which our allow-list rejects. */
    private static void requireCsrfHeader(HttpServletRequest req) {
        if (req.getHeader(CSRF_HEADER) == null) throw new BusinessException(HttpStatus.FORBIDDEN, "CSRF_HEADER_REQUIRED", "Missing X-Requested-With header");
    }

    private void throttle(HttpServletRequest req) {
        if (!limiter.tryAcquire(req.getRemoteAddr())) throw new BusinessException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "Too many requests, try again later");
    }
}
