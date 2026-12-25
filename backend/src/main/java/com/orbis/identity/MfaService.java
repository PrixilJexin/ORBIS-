package com.orbis.identity;

import com.orbis.audit.AuditService;
import com.orbis.common.BusinessException;
import com.orbis.common.SecretBox;
import com.orbis.common.Tokens;
import com.orbis.mail.Mailer;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Enrolment and verification of the second sign-in factor: an authenticator app (TOTP), with single-use recovery codes as a fallback. */
@Service
public class MfaService {
    static final int RECOVERY_CODES = 10;
    private static final String RECOVERY_ALPHABET = "abcdefghjkmnpqrstuvwxyz23456789";   // no 0/o, 1/l/i
    private static final SecureRandom RNG = new SecureRandom();

    public record Setup(String secret, String otpauthUri) {}
    public record RecoveryCodes(List<String> codes) {}

    private final AppUserRepository users;
    private final MfaRecoveryCodeRepository recovery;
    private final SecretBox box;
    private final PasswordEncoder encoder;
    private final AuditService audit;
    private final Mailer mailer;
    private final Clock clock;

    public MfaService(AppUserRepository users, MfaRecoveryCodeRepository recovery, SecretBox box, PasswordEncoder encoder, AuditService audit, Mailer mailer) {
        this.users = users;
        this.recovery = recovery;
        this.box = box;
        this.encoder = encoder;
        this.audit = audit;
        this.mailer = mailer;
        this.clock = Clock.systemUTC();
    }

    /** Starts (or restarts) enrolment. The seed only becomes active after a correct code has been confirmed. */
    @Transactional
    public Setup setup(UUID userId) {
        AppUser u = user(userId);
        if (u.isMfaEnabled()) throw BusinessException.conflict("MFA_ALREADY_ENABLED", "Two-step sign-in is already on; turn it off first to use a new device");
        String secret = Totp.newSecret();
        u.setMfaPendingSecretEnc(box.encrypt(secret));
        String label = URLEncoder.encode("ORBIS:" + u.getEmail(), StandardCharsets.UTF_8).replace("+", "%20");
        return new Setup(secret, "otpauth://totp/" + label + "?secret=" + secret + "&issuer=ORBIS&algorithm=SHA1&digits=6&period=30");
    }

    @Transactional
    public RecoveryCodes enable(UUID userId, String code) {
        AppUser u = user(userId);
        if (u.isMfaEnabled()) throw BusinessException.conflict("MFA_ALREADY_ENABLED", "Two-step sign-in is already on");
        if (u.getMfaPendingSecretEnc() == null) throw BusinessException.rule("MFA_SETUP_NOT_STARTED", "Start the setup first");
        String secret = box.decrypt(u.getMfaPendingSecretEnc());
        OptionalLong step = Totp.verify(secret, normalize(code), clock.instant().getEpochSecond(), null);
        if (step.isEmpty()) throw BusinessException.rule("INVALID_MFA_CODE", "That code is not correct. Check the time on your phone and try the current code");
        u.enableMfa(box.encrypt(secret), step.getAsLong());
        RecoveryCodes codes = newRecoveryCodes(u.getId());
        audit.record(u.getTenantId(), u.getId(), "MFA_ENABLED", "AppUser", u.getId(), null, null);
        mailer.send(u.getEmail(), "Two-step sign-in turned on for ORBIS", "Hello " + u.getFullName() + ",\n\nTwo-step sign-in was turned on for your ORBIS account. If this was not you, contact your administrator immediately.\n");
        return codes;
    }

    @Transactional
    public void disable(UUID userId, String password, String code) {
        AppUser u = user(userId);
        if (!u.isMfaEnabled()) return;
        if (!encoder.matches(password, u.getPasswordHash())) throw new BusinessException(HttpStatus.FORBIDDEN, "WRONG_PASSWORD", "The password is not correct");
        if (!verify(u, code)) throw BusinessException.rule("INVALID_MFA_CODE", "That code is not correct");
        u.disableMfa();
        recovery.deleteForUser(u.getId());
        audit.record(u.getTenantId(), u.getId(), "MFA_DISABLED", "AppUser", u.getId(), null, null);
        mailer.send(u.getEmail(), "Two-step sign-in turned off for ORBIS", "Hello " + u.getFullName() + ",\n\nTwo-step sign-in was turned off for your ORBIS account. If this was not you, contact your administrator immediately.\n");
    }

    @Transactional
    public RecoveryCodes regenerateRecoveryCodes(UUID userId, String code) {
        AppUser u = user(userId);
        if (!u.isMfaEnabled()) throw BusinessException.rule("MFA_NOT_ENABLED", "Two-step sign-in is not on");
        if (!verify(u, code)) throw BusinessException.rule("INVALID_MFA_CODE", "That code is not correct");
        recovery.deleteForUser(u.getId());
        audit.record(u.getTenantId(), u.getId(), "MFA_RECOVERY_CODES_REGENERATED", "AppUser", u.getId(), null, null);
        return newRecoveryCodes(u.getId());
    }

    @Transactional(readOnly = true)
    public long remainingRecoveryCodes(UUID userId) { return recovery.countByUserIdAndUsedAtIsNull(userId); }

    /** Checks an authenticator code (never the same 30-second code twice) or consumes a recovery code. */
    @Transactional
    public boolean verify(AppUser u, String rawCode) {
        if (!u.isMfaEnabled() || rawCode == null) return false;
        String code = normalize(rawCode);
        if (code.matches("\\d{6}")) {
            OptionalLong step = Totp.verify(box.decrypt(u.getMfaSecretEnc()), code, clock.instant().getEpochSecond(), u.getMfaLastStep());
            step.ifPresent(u::setMfaLastStep);
            return step.isPresent();
        }
        var rc = recovery.findByUserIdAndCodeHash(u.getId(), Tokens.hash(code)).filter(c -> !c.isUsed());
        if (rc.isEmpty()) return false;
        rc.get().markUsed();
        audit.record(u.getTenantId(), u.getId(), "MFA_RECOVERY_CODE_USED", "AppUser", u.getId(), null, java.util.Map.of("remaining", remainingRecoveryCodes(u.getId()) - 1));
        return true;
    }

    private RecoveryCodes newRecoveryCodes(UUID userId) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < RECOVERY_CODES; i++) {
            StringBuilder sb = new StringBuilder();
            for (int j = 0; j < 10; j++) { if (j == 5) sb.append('-'); sb.append(RECOVERY_ALPHABET.charAt(RNG.nextInt(RECOVERY_ALPHABET.length()))); }
            out.add(sb.toString());
            recovery.save(new MfaRecoveryCode(userId, Tokens.hash(sb.toString())));
        }
        return new RecoveryCodes(out);
    }

    private static String normalize(String code) { return code == null ? "" : code.replaceAll("\\s", "").toLowerCase(java.util.Locale.ROOT); }

    private AppUser user(UUID id) { return users.findById(id).orElseThrow(() -> BusinessException.notFound("User")); }
}
