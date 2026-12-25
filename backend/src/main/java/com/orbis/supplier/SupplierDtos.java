package com.orbis.supplier;

import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.UUID;

public final class SupplierDtos {
    private SupplierDtos() {}

    public record SupplierRequest(
        @Pattern(regexp = "[A-Za-z0-9-]{2,32}", message = "2-32 letters, digits or hyphens") String code,
        @NotBlank @Size(max = 200) String legalName,
        @Size(max = 200) String tradingName,
        @Size(max = 200) String contactPerson,
        @Email @Size(max = 254) String email,
        @Size(max = 40) String phone,
        @Size(max = 500) String address,
        @Pattern(regexp = "[A-Za-z]{2}", message = "must be a 2-letter ISO country code") String country,
        @Pattern(regexp = "[A-Za-z0-9 ]{4,32}", message = "invalid VAT identification number") String vatId,
        @Size(max = 64) String paymentTerms,
        @Size(max = 64) String bankAccountRef,
        /** For credit transfers; validated by checksum (ISO 13616), spaces allowed. */
        @Size(max = 42) String iban,
        @Size(max = 11) String bic,
        @Size(max = 64) String category,
        @Size(max = 4000) String notes) {}

    public record StatusRequest(@NotNull SupplierStatus status) {}

    public record SupplierView(UUID id, String code, String legalName, String tradingName, String contactPerson, String email, String phone,
                               String address, String country, String vatId, String paymentTerms, String bankAccountRef, String iban, String bic, String category,
                               SupplierStatus status, String notes, Instant createdAt, Instant updatedAt) {
        public static SupplierView of(Supplier s) {
            return new SupplierView(s.getId(), s.getCode(), s.getLegalName(), s.getTradingName(), s.getContactPerson(), s.getEmail(), s.getPhone(),
                    s.getAddress(), s.getCountry(), s.getVatId(), s.getPaymentTerms(), s.getBankAccountRef(), s.getIban(), s.getBic(), s.getCategory(), s.getStatus(),
                    s.getNotes(), s.getCreatedAt(), s.getUpdatedAt());
        }
    }

    /** Minimal supplier reference shared with other modules. */
    /** What a credit transfer to the supplier needs. */
    public record SupplierBank(UUID id, String code, String legalName, String iban, String bic) {}

    public record SupplierRef(UUID id, String code, String legalName, String paymentTerms, String address, String vatId, SupplierStatus status) {}
}
