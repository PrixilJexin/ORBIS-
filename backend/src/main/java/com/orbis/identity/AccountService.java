package com.orbis.identity;

import com.orbis.audit.AuditService;
import com.orbis.common.BusinessException;
import com.orbis.common.Tokens;
import com.orbis.mail.Mailer;
import com.orbis.organization.OrganizationRepository;
import com.orbis.organization.OrganizationStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Password reset, password change and e-mail verification. Tokens are random, single-use, short-lived and stored only as hashes. */
@Service
public class AccountService {
    static final Duration RESET_TTL = Duration.ofHours(1);
    static final Duration VERIFY_TTL = Duration.ofHours(48);

    private final AppUserRepository users;
    private final OrganizationRepository orgs;
    private final UserTokenRepository tokens;
    private final RefreshTokenRepository refreshTokens;
    private final PasswordEncoder encoder;
    private final AuditService audit;
    private final Mailer mailer;

    public AccountService(AppUserRepository users, OrganizationRepository orgs, UserTokenRepository tokens, RefreshTokenRepository refreshTokens,
                          PasswordEncoder encoder, AuditService audit, Mailer mailer) {
        this.users = users;
        this.orgs = orgs;
        this.tokens = tokens;
        this.refreshTokens = refreshTokens;
        this.encoder = encoder;
        this.audit = audit;
        this.mailer = mailer;
    }

    /** Always succeeds from the caller's point of view: the response never reveals whether the address has an account. */
    @Transactional
    public void requestPasswordReset(String email) {
        AppUser u = users.findByEmailIgnoreCase(email.trim()).orElse(null);
        if (u == null || !canSignIn(u)) return;
        String raw = issue(u, UserToken.Purpose.PASSWORD_RESET, RESET_TTL);
        audit.record(u.getTenantId(), u.getId(), "PASSWORD_RESET_REQUESTED", "AppUser", u.getId(), null, null);
        mailer.send(u.getEmail(), "Reset your ORBIS password",
                "Hello " + u.getFullName() + ",\n\nSomeone asked to reset the password of your ORBIS account. If that was you, choose a new password here (the link works once and expires in 1 hour):\n\n"
                        + mailer.link("/reset-password?token=" + raw) + "\n\nIf you did not ask for this, you can ignore this e-mail; your password has not changed.\n");
    }

    @Transactional
    public void resetPassword(String rawToken, String newPassword) {
        UserToken t = usable(rawToken, UserToken.Purpose.PASSWORD_RESET, "INVALID_RESET_TOKEN", "The reset link is invalid or has expired");
        AppUser u = users.findById(t.getUserId()).filter(this::canSignIn)
                .orElseThrow(() -> new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_RESET_TOKEN", "The reset link is invalid or has expired"));
        t.markUsed();
        tokens.invalidateOpen(u.getId(), UserToken.Purpose.PASSWORD_RESET);
        u.setPasswordHash(encoder.encode(newPassword));
        u.markEmailVerified();   // the link reached the mailbox, which proves control of it
        refreshTokens.revokeAllForUser(u.getId());
        audit.record(u.getTenantId(), u.getId(), "PASSWORD_RESET", "AppUser", u.getId(), null, null);
        mailer.send(u.getEmail(), "Your ORBIS password was changed",
                "Hello " + u.getFullName() + ",\n\nThe password of your ORBIS account was just changed and all sessions were signed out. If this was not you, contact your administrator immediately.\n");
    }

    @Transactional
    public void changePassword(UUID userId, String current, String next) {
        AppUser u = users.findById(userId).orElseThrow(() -> BusinessException.notFound("User"));
        if (!encoder.matches(current, u.getPasswordHash())) throw new BusinessException(HttpStatus.FORBIDDEN, "WRONG_PASSWORD", "The current password is not correct");
        if (encoder.matches(next, u.getPasswordHash())) throw BusinessException.rule("PASSWORD_UNCHANGED", "The new password must differ from the current one");
        u.setPasswordHash(encoder.encode(next));
        refreshTokens.revokeAllForUser(u.getId());   // other sessions end; the caller's access token stays valid until it expires
        audit.record(u.getTenantId(), u.getId(), "PASSWORD_CHANGED", "AppUser", u.getId(), null, null);
        mailer.send(u.getEmail(), "Your ORBIS password was changed", "Hello " + u.getFullName() + ",\n\nThe password of your ORBIS account was changed. If this was not you, contact your administrator immediately.\n");
    }

    @Transactional
    public void sendVerification(AppUser u) {
        if (u.getEmailVerifiedAt() != null) return;
        String raw = issue(u, UserToken.Purpose.EMAIL_VERIFY, VERIFY_TTL);
        mailer.send(u.getEmail(), "Confirm your e-mail address for ORBIS",
                "Hello " + u.getFullName() + ",\n\nPlease confirm that this is your e-mail address (the link expires in 48 hours):\n\n" + mailer.link("/verify-email?token=" + raw) + "\n");
    }

    @Transactional
    public void resendVerification(UUID userId) {
        sendVerification(users.findById(userId).orElseThrow(() -> BusinessException.notFound("User")));
    }

    @Transactional
    public void verifyEmail(String rawToken) {
        UserToken t = usable(rawToken, UserToken.Purpose.EMAIL_VERIFY, "INVALID_VERIFICATION_TOKEN", "The confirmation link is invalid or has expired");
        AppUser u = users.findById(t.getUserId()).orElseThrow(() -> new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_VERIFICATION_TOKEN", "The confirmation link is invalid or has expired"));
        t.markUsed();
        u.markEmailVerified();
        audit.record(u.getTenantId(), u.getId(), "EMAIL_VERIFIED", "AppUser", u.getId(), null, null);
    }

    @Transactional
    public AuthDtos.UserView setEmailNotifications(UUID userId, boolean enabled) {
        AppUser u = users.findById(userId).orElseThrow(() -> BusinessException.notFound("User"));
        u.setNotifyEmail(enabled);
        return AuthDtos.UserView.of(u);
    }

    private String issue(AppUser u, UserToken.Purpose purpose, Duration ttl) {
        tokens.invalidateOpen(u.getId(), purpose);
        String raw = Tokens.random();
        tokens.save(new UserToken(u.getId(), purpose, Tokens.hash(raw), Instant.now().plus(ttl)));
        return raw;
    }

    private UserToken usable(String raw, UserToken.Purpose purpose, String code, String message) {
        return tokens.findByTokenHashAndPurpose(Tokens.hash(raw), purpose).filter(UserToken::usable)
                .orElseThrow(() -> new BusinessException(HttpStatus.BAD_REQUEST, code, message));
    }

    private boolean canSignIn(AppUser u) {
        if (u.getStatus() != UserStatus.ACTIVE) return false;
        return u.getTenantId() == null || orgs.findById(u.getTenantId()).map(o -> o.getStatus() == OrganizationStatus.ACTIVE).orElse(false);
    }
}
