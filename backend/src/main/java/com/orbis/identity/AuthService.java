package com.orbis.identity;

import com.orbis.audit.AuditService;
import com.orbis.common.BusinessException;
import com.orbis.common.Tokens;
import com.orbis.mail.Mailer;
import com.orbis.identity.AuthDtos.*;
import com.orbis.organization.*;
import com.orbis.security.JwtService;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {


    private final AppUserRepository users;
    private final OrganizationRepository orgs;
    private final RefreshTokenRepository refreshTokens;
    private final SessionService sessions;
    private final InvitationRepository invitations;
    private final PasswordEncoder encoder;
    private final JwtService jwt;
    private final AuditService audit;
    private final Duration refreshTtl;
    private final String dummyHash;
    private final Mailer mailer;
    private final AccountService accounts;
    private final MfaService mfa;
    private final UserTokenRepository userTokens;
    static final Duration MFA_CHALLENGE_TTL = Duration.ofMinutes(5);
    static final int MFA_MAX_ATTEMPTS = 5;

    public AuthService(AppUserRepository users, OrganizationRepository orgs, RefreshTokenRepository refreshTokens, SessionService sessions,
                       InvitationRepository invitations, PasswordEncoder encoder, JwtService jwt, AuditService audit,
                       Mailer mailer, AccountService accounts, MfaService mfa, UserTokenRepository userTokens, @Value("${orbis.refresh-ttl-days:14}") long refreshDays) {
        this.users = users;
        this.orgs = orgs;
        this.refreshTokens = refreshTokens;
        this.sessions = sessions;
        this.invitations = invitations;
        this.encoder = encoder;
        this.jwt = jwt;
        this.audit = audit;
        this.mailer = mailer;
        this.accounts = accounts;
        this.mfa = mfa;
        this.userTokens = userTokens;
        this.refreshTtl = Duration.ofDays(refreshDays);
        this.dummyHash = encoder.encode("orbis-timing-equalizer");
    }

    @Transactional
    public Session register(RegisterRequest r) {
        if (users.existsByEmailIgnoreCase(r.email())) throw BusinessException.conflict("EMAIL_TAKEN", "An account with this email already exists");
        Organization org = orgs.save(new Organization(r.organizationName().trim(), r.country()));
        AppUser owner = users.save(new AppUser(org.getId(), r.email(), encoder.encode(r.password()), r.fullName().trim(), Set.of(Role.ORG_OWNER)));
        audit.record(org.getId(), owner.getId(), "ORGANIZATION_REGISTERED", "Organization", org.getId(), null,
                Map.of("legalName", org.getLegalName(), "ownerEmail", owner.getEmail()));
        accounts.sendVerification(owner);
        return startSession(owner, UUID.randomUUID());
    }

    @Transactional
    public LoginResult login(String email, String password) {
        AppUser u = users.findByEmailIgnoreCase(email.trim()).orElse(null);
        // constant-ish time: always run one BCrypt comparison
        boolean ok = encoder.matches(password, u != null ? u.getPasswordHash() : dummyHash) && u != null;
        if (!ok) throw new BusinessException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Invalid email or password");
        assertCanSignIn(u);
        if (u.isMfaEnabled()) {
            String raw = Tokens.random();
            userTokens.invalidateOpen(u.getId(), UserToken.Purpose.MFA_CHALLENGE);
            userTokens.save(new UserToken(u.getId(), UserToken.Purpose.MFA_CHALLENGE, Tokens.hash(raw), Instant.now().plus(MFA_CHALLENGE_TTL)));
            return new LoginResult(null, new MfaChallenge(true, raw, MFA_CHALLENGE_TTL.toSeconds()));
        }
        audit.record(u.getTenantId(), u.getId(), "LOGIN", "AppUser", u.getId(), null, null);
        return new LoginResult(startSession(u, UUID.randomUUID()), null);
    }

    /** Second sign-in step. A challenge survives at most five wrong codes, then the password has to be entered again. */
    @Transactional(noRollbackFor = BusinessException.class)
    public Session completeMfaLogin(String challenge, String code) {
        UserToken t = userTokens.findByTokenHashAndPurpose(Tokens.hash(challenge), UserToken.Purpose.MFA_CHALLENGE).filter(UserToken::usable)
                .orElseThrow(() -> new BusinessException(HttpStatus.UNAUTHORIZED, "MFA_CHALLENGE_EXPIRED", "The sign-in has expired, please enter your password again"));
        AppUser u = users.findById(t.getUserId()).orElseThrow(() -> new BusinessException(HttpStatus.UNAUTHORIZED, "MFA_CHALLENGE_EXPIRED", "The sign-in has expired, please enter your password again"));
        assertCanSignIn(u);
        if (!mfa.verify(u, code)) {
            if (t.failedAttempt() >= MFA_MAX_ATTEMPTS) t.markUsed();
            audit.record(u.getTenantId(), u.getId(), "MFA_FAILED", "AppUser", u.getId(), null, null);
            throw new BusinessException(HttpStatus.UNAUTHORIZED, "INVALID_MFA_CODE", "That code is not correct");
        }
        t.markUsed();
        audit.record(u.getTenantId(), u.getId(), "LOGIN", "AppUser", u.getId(), null, java.util.Map.of("mfa", true));
        return startSession(u, UUID.randomUUID());
    }

    /** noRollbackFor: token-reuse detection must persist the family revocation even though we then fail the request. */
    @Transactional(noRollbackFor = BusinessException.class)
    public Session refresh(String rawToken) {
        RefreshToken t = refreshTokens.findByTokenHash(Tokens.hash(rawToken)).orElseThrow(AuthService::invalidRefresh);
        if (t.isRotated() || t.isRevoked()) {
            sessions.end(t.getFamilyId());
            if (t.isRotated() && !t.isRevoked()) {
                audit.record(null, t.getUserId(), "REFRESH_TOKEN_REUSE_DETECTED", "AppUser", t.getUserId(), null, null);
            }
            throw invalidRefresh();
        }
        if (t.getExpiresAt().isBefore(Instant.now())) throw invalidRefresh();
        AppUser u = users.findById(t.getUserId()).orElseThrow(AuthService::invalidRefresh);
        assertCanSignIn(u);
        t.markRotated();
        return startSession(u, t.getFamilyId(), true);
    }

    @Transactional
    public void logout(String rawToken) {
        if (rawToken == null) return;
        refreshTokens.findByTokenHash(Tokens.hash(rawToken)).ifPresent(t -> sessions.end(t.getFamilyId()));
    }

    @Transactional
    public Session acceptInvitation(AcceptInvitationRequest r) {
        Invitation inv = invitations.findByTokenHash(Tokens.hash(r.token()))
                .filter(i -> !i.isAccepted() && i.getExpiresAt().isAfter(Instant.now()))
                .orElseThrow(() -> new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_INVITATION", "Invitation is invalid or expired"));
        if (users.existsByEmailIgnoreCase(inv.getEmail())) throw BusinessException.conflict("EMAIL_TAKEN", "An account with this email already exists");
        AppUser u = users.save(new AppUser(inv.getTenantId(), inv.getEmail(), encoder.encode(r.password()), r.fullName().trim(), Set.of(inv.getRole())));
        if (mailer.enabled()) u.markEmailVerified();   // the token only reached this person by e-mail; with no mail server the inviter handed it over
        inv.markAccepted();
        audit.record(inv.getTenantId(), u.getId(), "INVITATION_ACCEPTED", "AppUser", u.getId(), null,
                Map.of("email", u.getEmail(), "role", inv.getRole().name()));
        return startSession(u, UUID.randomUUID());
    }

    @Transactional(readOnly = true)
    public UserView me(UUID userId) {
        AppUser u = users.findById(userId).orElseThrow(() -> BusinessException.notFound("User"));
        return UserView.of(u, orgRequiresMfa(u));
    }

    private void assertCanSignIn(AppUser u) {
        if (u.getStatus() != UserStatus.ACTIVE) throw new BusinessException(HttpStatus.FORBIDDEN, "USER_DISABLED", "Account is not active");
        if (u.getTenantId() != null) {
            OrganizationStatus s = orgs.findById(u.getTenantId()).map(Organization::getStatus).orElse(OrganizationStatus.DELETION_PENDING);
            if (s == OrganizationStatus.DELETION_PENDING) throw new BusinessException(HttpStatus.FORBIDDEN, "ORG_DELETED", "This organization has been deleted");
            if (s != OrganizationStatus.ACTIVE) throw new BusinessException(HttpStatus.FORBIDDEN, "ORG_SUSPENDED", "Organization is suspended");
        }
    }

    private Session startSession(AppUser u, UUID family) { return startSession(u, family, false); }

    private Session startSession(AppUser u, UUID family, boolean refreshed) {
        String raw = Tokens.random();
        Instant expires = Instant.now().plus(refreshTtl);
        refreshTokens.save(new RefreshToken(u.getId(), family, Tokens.hash(raw), expires));
        if (refreshed) sessions.refreshed(family, u.getId(), expires); else sessions.opened(family, u.getId(), expires);
        var resp = new TokenResponse(jwt.issue(u.getId(), u.getTenantId(), family), jwt.accessTtl().toSeconds(), UserView.of(u, orgRequiresMfa(u)));
        return new Session(resp, raw);
    }

    private boolean orgRequiresMfa(AppUser u) {
        return u.getTenantId() != null && orgs.findById(u.getTenantId()).map(Organization::isRequireMfa).orElse(false);
    }

    private static BusinessException invalidRefresh() {
        return new BusinessException(HttpStatus.UNAUTHORIZED, "INVALID_REFRESH_TOKEN", "Session expired, please sign in again");
    }
}
