package com.orbis.organization;

import com.orbis.identity.Role;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

public final class OrganizationDtos {
    private OrganizationDtos() {}

    public record OrganizationView(UUID id, String legalName, String country, String currency, String timeZone, String taxId,
                                   String address, String contactEmail, String contactPhone, boolean segregationOfDuties, boolean allowNegativeStock, java.math.BigDecimal priceTolerancePercent, boolean requireMfa, OrganizationStatus status, Instant createdAt,
                                   String iban, String bic, boolean budgetBlocking) {
        public static OrganizationView of(Organization o) {
            return new OrganizationView(o.getId(), o.getLegalName(), o.getCountry(), o.getCurrency(), o.getTimeZone(), o.getTaxId(),
                    o.getAddress(), o.getContactEmail(), o.getContactPhone(), o.isSegregationOfDuties(), o.isAllowNegativeStock(), o.getPriceTolerancePercent(), o.isRequireMfa(), o.getStatus(), o.getCreatedAt(),
                    o.getIban(), o.getBic(), o.isBudgetBlocking());
        }
    }

    public record UpdateOrganizationRequest(
        @NotBlank @Size(max = 200) String legalName,
        @NotBlank @Pattern(regexp = "[A-Za-z]{2}") String country,
        @NotBlank @Pattern(regexp = "[A-Za-z]{3}") String currency,
        @NotBlank @Size(max = 64) String timeZone,
        @Size(max = 64) String taxId,
        @Size(max = 500) String address,
        @Email @Size(max = 254) String contactEmail,
        @Size(max = 40) String contactPhone,
        Boolean segregationOfDuties,
        Boolean allowNegativeStock,
        @jakarta.validation.constraints.DecimalMin("0") @jakarta.validation.constraints.DecimalMax("100") @jakarta.validation.constraints.Digits(integer = 3, fraction = 2) java.math.BigDecimal priceTolerancePercent,
        Boolean requireMfa,
        /** true: a submission over budget is refused; false (default): it goes through with a warning to finance. */
        Boolean budgetBlocking) {}

    /** The account suppliers are paid from. Both empty removes it. */
    public record BankAccountRequest(@Size(max = 42) String iban, @Size(max = 11) String bic) {}

    public record InviteRequest(@NotBlank @Email @Size(max = 254) String email, @NotNull Role role) {}

    /** The raw token is returned exactly once; only its hash is stored. Delivered by email when SMTP is configured. */
    public record InvitationView(UUID id, String email, Role role, Instant expiresAt, String token) {}

    public record UpdateRolesRequest(@NotEmpty Set<Role> roles) {}

    public record UpdateStatusRequest(@NotNull com.orbis.identity.UserStatus status) {}
}
