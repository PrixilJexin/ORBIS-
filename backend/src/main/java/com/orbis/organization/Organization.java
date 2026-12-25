package com.orbis.organization;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "organization")
public class Organization {
    @Id private UUID id;
    @Column(name = "legal_name", nullable = false) private String legalName;
    @JdbcTypeCode(SqlTypes.CHAR) @Column(nullable = false, length = 2) private String country;
    @JdbcTypeCode(SqlTypes.CHAR) @Column(nullable = false, length = 3) private String currency = "EUR";
    @Column(name = "time_zone", nullable = false) private String timeZone = "Europe/Berlin";
    @Column(name = "tax_id") private String taxId;
    private String address;
    @Column(name = "contact_email") private String contactEmail;
    @Column(name = "contact_phone") private String contactPhone;
    @Column(name = "segregation_of_duties", nullable = false) private boolean segregationOfDuties = true;
    @Column(name = "allow_negative_stock", nullable = false) private boolean allowNegativeStock = false;
    @Column(name = "require_mfa", nullable = false) private boolean requireMfa = false;
    @Column(name = "budget_blocking", nullable = false) private boolean budgetBlocking = false;
    @Column(name = "price_tolerance_percent", nullable = false) private java.math.BigDecimal priceTolerancePercent = new java.math.BigDecimal("2.00");
    @Enumerated(EnumType.STRING) @Column(nullable = false) private OrganizationStatus status = OrganizationStatus.ACTIVE;
    @Column(name = "deletion_requested_at") private java.time.Instant deletionRequestedAt;
    @Column(name = "purge_after") private java.time.Instant purgeAfter;
    @Column(name = "created_at", nullable = false) private Instant createdAt;
    @Column(name = "updated_at", nullable = false) private Instant updatedAt;
    @Version private Long version;

    protected Organization() {}

    public Organization(String legalName, String country) {
        this.id = UUID.randomUUID();
        this.legalName = legalName;
        this.country = country.toUpperCase();
    }

    @PrePersist void onCreate() { createdAt = updatedAt = Instant.now(); }
    @PreUpdate void onUpdate() { updatedAt = Instant.now(); }

    public UUID getId() { return id; }
    public String getLegalName() { return legalName; }
    public String getCountry() { return country; }
    public String getCurrency() { return currency; }
    public String getTimeZone() { return timeZone; }
    public String getTaxId() { return taxId; }
    public String getAddress() { return address; }
    public String getContactEmail() { return contactEmail; }
    public String getContactPhone() { return contactPhone; }
    public boolean isSegregationOfDuties() { return segregationOfDuties; }
    public void setSegregationOfDuties(boolean v) { segregationOfDuties = v; }
    public java.math.BigDecimal getPriceTolerancePercent() { return priceTolerancePercent; }
    public void setPriceTolerancePercent(java.math.BigDecimal v) { priceTolerancePercent = v; }
    public boolean isAllowNegativeStock() { return allowNegativeStock; }
    public boolean isRequireMfa() { return requireMfa; }
    public void setRequireMfa(boolean v) { requireMfa = v; }
    public boolean isBudgetBlocking() { return budgetBlocking; }
    public void setBudgetBlocking(boolean v) { budgetBlocking = v; }
    public void setAllowNegativeStock(boolean v) { allowNegativeStock = v; }
    public OrganizationStatus getStatus() { return status; }
    public java.time.Instant getDeletionRequestedAt() { return deletionRequestedAt; }
    public java.time.Instant getPurgeAfter() { return purgeAfter; }
    public void scheduleDeletion(java.time.Instant purgeAfter) { status = OrganizationStatus.DELETION_PENDING; deletionRequestedAt = java.time.Instant.now(); this.purgeAfter = purgeAfter; }
    public void cancelDeletion() { status = OrganizationStatus.ACTIVE; deletionRequestedAt = null; purgeAfter = null; }
    public Instant getCreatedAt() { return createdAt; }
    public void setStatus(OrganizationStatus s) { status = s; }

    @Column(name = "iban") private String iban;
    @Column(name = "bic") private String bic;
    public String getIban() { return iban; }
    public String getBic() { return bic; }
    public void setBankAccount(String iban, String bic) { this.iban = iban; this.bic = bic; }

    public void updateProfile(String legalName, String country, String currency, String timeZone,
                              String taxId, String address, String contactEmail, String contactPhone) {
        this.legalName = legalName;
        this.country = country.toUpperCase();
        this.currency = currency.toUpperCase();
        this.timeZone = timeZone;
        this.taxId = taxId;
        this.address = address;
        this.contactEmail = contactEmail;
        this.contactPhone = contactPhone;
    }
}
