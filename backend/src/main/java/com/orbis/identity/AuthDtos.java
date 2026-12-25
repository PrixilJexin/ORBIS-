package com.orbis.identity;

import jakarta.validation.constraints.*;
import java.util.Set;
import java.util.UUID;

public final class AuthDtos {
    private AuthDtos() {}

    public record RegisterRequest(
        @NotBlank @Size(max = 200) String organizationName,
        @NotBlank @Pattern(regexp = "[A-Za-z]{2}", message = "must be a 2-letter ISO country code") String country,
        @NotBlank @Email @Size(max = 254) String email,
        @NotBlank @Size(max = 200) String fullName,
        @NotBlank @Size(min = 12, max = 128, message = "must be 12-128 characters") String password) {}

    public record LoginRequest(@NotBlank @Email String email, @NotBlank String password) {}

    public record AcceptInvitationRequest(
        @NotBlank String token,
        @NotBlank @Size(max = 200) String fullName,
        @NotBlank @Size(min = 12, max = 128, message = "must be 12-128 characters") String password) {}

    public record UserView(UUID id, UUID tenantId, String email, String fullName, UserStatus status, Set<Role> roles, Set<Permission> permissions,
                           boolean emailVerified, boolean emailNotifications, boolean mfaEnabled, boolean mfaSetupRequired) {
        public static UserView of(AppUser u) { return of(u, false); }

        /** @param orgRequiresMfa whether the user's organization makes two-step sign-in mandatory */
        public static UserView of(AppUser u, boolean orgRequiresMfa) {
            return new UserView(u.getId(), u.getTenantId(), u.getEmail(), u.getFullName(), u.getStatus(), u.getRoles(), RolePermissions.of(u.getRoles()),
                    u.getEmailVerifiedAt() != null, u.isNotifyEmail(), u.isMfaEnabled(), orgRequiresMfa && !u.isMfaEnabled());
        }
    }

    public record ForgotPasswordRequest(@NotBlank @Email @Size(max = 254) String email) {}

    public record ResetPasswordRequest(@NotBlank String token,
        @NotBlank @Size(min = 12, max = 128, message = "must be 12-128 characters") String password) {}

    public record ChangePasswordRequest(@NotBlank String currentPassword,
        @NotBlank @Size(min = 12, max = 128, message = "must be 12-128 characters") String newPassword) {}

    public record VerifyEmailRequest(@NotBlank String token) {}

    public record PreferencesRequest(@NotNull Boolean emailNotifications) {}

    public record MfaLoginRequest(@NotBlank String challenge, @NotBlank @Size(max = 32) String code) {}

    public record MfaCodeRequest(@NotBlank @Size(max = 32) String code) {}

    public record MfaDisableRequest(@NotBlank String password, @NotBlank @Size(max = 32) String code) {}

    /** Answer to a correct password when the account uses two-step sign-in: no session yet, only a short-lived challenge. */
    public record MfaChallenge(boolean mfaRequired, String challenge, long expiresInSeconds) {}

    /** Internal: either a full session or an MFA challenge. */
    public record LoginResult(Session session, MfaChallenge challenge) {}

    public record TokenResponse(String accessToken, long expiresInSeconds, UserView user) {}

    /** Internal: access token plus the raw refresh token destined for the cookie. */
    public record Session(TokenResponse response, String refreshToken) {}
}
