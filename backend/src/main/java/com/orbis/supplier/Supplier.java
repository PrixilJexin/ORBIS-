package com.orbis.supplier;

import com.orbis.tenancy.TenantOwnedEntity;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "supplier")
public class Supplier extends TenantOwnedEntity {
    @Column(nullable = false) private String code;
    @Column(name = "legal_name", nullable = false) private String legalName;
    @Column(name = "trading_name") private String tradingName;
    @Column(name = "contact_person") private String contactPerson;
    private String email;
    private String phone;
    private String address;
    @JdbcTypeCode(SqlTypes.CHAR) @Column(length = 2) private String country;
    @Column(name = "vat_id") private String vatId;
    @Column(name = "payment_terms") private String paymentTerms;
    @Column(name = "bank_account_ref") private String bankAccountRef;
    private String iban;
    private String bic;
    private String category;
    @Enumerated(EnumType.STRING) @Column(nullable = false) private SupplierStatus status = SupplierStatus.ACTIVE;
    private String notes;
    @Column(name = "archived_at") private Instant archivedAt;

    protected Supplier() {}

    public Supplier(UUID tenantId, String code) {
        super(tenantId);
        this.code = code;
    }

    public void apply(SupplierDtos.SupplierRequest r) {
        legalName = r.legalName().trim();
        tradingName = r.tradingName();
        contactPerson = r.contactPerson();
        email = r.email();
        phone = r.phone();
        address = r.address();
        country = r.country() == null ? null : r.country().toUpperCase();
        vatId = r.vatId();
        paymentTerms = r.paymentTerms();
        bankAccountRef = r.bankAccountRef();
        iban = com.orbis.common.BankAccount.requireIban(r.iban());
        bic = com.orbis.common.BankAccount.requireBic(r.bic());
        category = r.category();
        notes = r.notes();
    }

    public void archive() { status = SupplierStatus.ARCHIVED; archivedAt = Instant.now(); }
    public void setStatus(SupplierStatus s) { status = s; }

    public String getCode() { return code; }
    public String getLegalName() { return legalName; }
    public String getTradingName() { return tradingName; }
    public String getContactPerson() { return contactPerson; }
    public String getEmail() { return email; }
    public String getPhone() { return phone; }
    public String getAddress() { return address; }
    public String getCountry() { return country; }
    public String getVatId() { return vatId; }
    public String getPaymentTerms() { return paymentTerms; }
    public String getBankAccountRef() { return bankAccountRef; }
    public String getIban() { return iban; }
    public String getBic() { return bic; }
    public String getCategory() { return category; }
    public SupplierStatus getStatus() { return status; }
    public String getNotes() { return notes; }
    public Instant getArchivedAt() { return archivedAt; }
}
