package com.orbis.budget;

import com.orbis.tenancy.TenantOwnedEntity;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "budget")
public class Budget extends TenantOwnedEntity {
    @Column(nullable = false) private String department;
    @Column(name = "department_key", nullable = false) private String departmentKey;
    @Column(nullable = false) private int year;
    @Column(nullable = false) private BigDecimal amount;
    @JdbcTypeCode(SqlTypes.CHAR) @Column(nullable = false, length = 3) private String currency;

    protected Budget() {}

    Budget(UUID tenantId, String department, int year, BigDecimal amount, String currency) {
        super(tenantId);
        this.department = department;
        this.departmentKey = keyOf(department);
        this.year = year;
        this.amount = amount;
        this.currency = currency;
    }

    static String keyOf(String department) { return department.trim().toLowerCase(); }

    void setAmount(BigDecimal amount) { this.amount = amount; }

    public String getDepartment() { return department; }
    public int getYear() { return year; }
    public BigDecimal getAmount() { return amount; }
    public String getCurrency() { return currency; }
}
