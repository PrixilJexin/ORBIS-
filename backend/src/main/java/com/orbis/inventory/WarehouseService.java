package com.orbis.inventory;

import com.orbis.audit.AuditService;
import com.orbis.common.BusinessException;
import com.orbis.identity.UserDirectory;
import com.orbis.identity.UserStatus;
import com.orbis.inventory.InventoryDtos.*;
import com.orbis.tenancy.TenantContext;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WarehouseService {
    private final WarehouseRepository warehouses;
    private final UserDirectory users;
    private final AuditService audit;

    public WarehouseService(WarehouseRepository warehouses, UserDirectory users, AuditService audit) {
        this.warehouses = warehouses;
        this.users = users;
        this.audit = audit;
    }

    @PreAuthorize("hasAuthority('WAREHOUSE_WRITE')")
    @Transactional
    public WarehouseView create(WarehouseRequest r) {
        UUID tid = TenantContext.requireTenantId();
        String code = r.code().trim().toUpperCase();
        if (warehouses.existsByTenantIdAndCodeIgnoreCase(tid, code)) throw BusinessException.conflict("WAREHOUSE_CODE_TAKEN", "Warehouse code already exists");
        Warehouse w = new Warehouse(tid, code);
        w.apply(r.name(), r.address(), manager(tid, r.managerId()));
        warehouses.save(w);
        audit.record(tid, TenantContext.currentUserId(), "WAREHOUSE_CREATED", "Warehouse", w.getId(), null, Map.of("code", code, "name", w.getName()));
        return view(w);
    }

    @PreAuthorize("hasAuthority('WAREHOUSE_WRITE')")
    @Transactional
    public WarehouseView update(UUID id, WarehouseRequest r) {
        Warehouse w = load(id);
        if (!w.getCode().equalsIgnoreCase(r.code().trim())) throw BusinessException.rule("CODE_IMMUTABLE", "Warehouse code cannot be changed");
        w.apply(r.name(), r.address(), manager(w.getTenantId(), r.managerId()));
        audit.record(w.getTenantId(), TenantContext.currentUserId(), "WAREHOUSE_UPDATED", "Warehouse", id, null, Map.of("name", w.getName()));
        return view(w);
    }

    @PreAuthorize("hasAuthority('WAREHOUSE_WRITE')")
    @Transactional
    public WarehouseView changeStatus(UUID id, WarehouseStatus status) {
        Warehouse w = load(id);
        WarehouseStatus old = w.getStatus();
        w.setStatus(status);
        audit.record(w.getTenantId(), TenantContext.currentUserId(), "WAREHOUSE_STATUS_CHANGED", "Warehouse", id, Map.of("status", old.name()), Map.of("status", status.name()));
        return view(w);
    }

    @PreAuthorize("hasAuthority('WAREHOUSE_READ')")
    @Transactional(readOnly = true)
    public WarehouseView get(UUID id) { return view(load(id)); }

    @PreAuthorize("hasAuthority('WAREHOUSE_READ')")
    @Transactional(readOnly = true)
    public List<WarehouseView> list() {
        UUID tid = TenantContext.requireTenantId();
        List<Warehouse> list = warehouses.findByTenantIdOrderByCodeAsc(tid);
        Map<UUID, String> names = users.names(tid, list.stream().map(Warehouse::getManagerId).filter(Objects::nonNull).collect(Collectors.toSet()));
        return list.stream().map(w -> view(w, names)).toList();
    }

    // ---------- internal API ----------

    @Transactional(readOnly = true)
    public Warehouse requireActive(UUID tenantId, UUID id) {
        Warehouse w = warehouses.findByIdAndTenantId(id, tenantId).orElseThrow(() -> BusinessException.notFound("Warehouse"));
        if (w.getStatus() != WarehouseStatus.ACTIVE) throw BusinessException.rule("WAREHOUSE_INACTIVE", "Warehouse " + w.getCode() + " is inactive");
        return w;
    }

    @Transactional(readOnly = true)
    public Map<UUID, Warehouse> byIds(UUID tenantId, Collection<UUID> ids) {
        Map<UUID, Warehouse> out = new HashMap<>();
        if (!ids.isEmpty()) warehouses.findByTenantIdAndIdIn(tenantId, ids).forEach(w -> out.put(w.getId(), w));
        return out;
    }

    private Warehouse load(UUID id) {
        return warehouses.findByIdAndTenantId(id, TenantContext.requireTenantId()).orElseThrow(() -> BusinessException.notFound("Warehouse"));
    }

    private UUID manager(UUID tid, UUID managerId) {
        if (managerId == null) return null;
        var u = users.find(tid, managerId).orElseThrow(() -> BusinessException.notFound("Manager"));
        if (u.status() != UserStatus.ACTIVE) throw BusinessException.rule("MANAGER_INACTIVE", "Manager account is not active");
        return u.id();
    }

    private WarehouseView view(Warehouse w) {
        return view(w, w.getManagerId() == null ? Map.of() : users.names(w.getTenantId(), List.of(w.getManagerId())));
    }

    private static WarehouseView view(Warehouse w, Map<UUID, String> names) {
        return new WarehouseView(w.getId(), w.getCode(), w.getName(), w.getAddress(), w.getManagerId(),
                w.getManagerId() == null ? null : names.get(w.getManagerId()), w.getStatus());
    }
}
