package com.orbis.inventory;

import com.orbis.tenancy.TenantOwnedEntity;
import jakarta.persistence.*;
import java.util.UUID;

@Entity
@Table(name = "warehouse")
public class Warehouse extends TenantOwnedEntity {
    @Column(nullable = false) private String code;
    @Column(nullable = false) private String name;
    private String address;
    @Column(name = "manager_id") private UUID managerId;
    @Enumerated(EnumType.STRING) @Column(nullable = false) private WarehouseStatus status = WarehouseStatus.ACTIVE;

    protected Warehouse() {}

    public Warehouse(UUID tenantId, String code) {
        super(tenantId);
        this.code = code;
    }

    public void apply(String name, String address, UUID managerId) {
        this.name = name.trim();
        this.address = address;
        this.managerId = managerId;
    }

    public void setStatus(WarehouseStatus s) { status = s; }

    public String getCode() { return code; }
    public String getName() { return name; }
    public String getAddress() { return address; }
    public UUID getManagerId() { return managerId; }
    public WarehouseStatus getStatus() { return status; }
}
