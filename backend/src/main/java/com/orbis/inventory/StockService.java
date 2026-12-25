package com.orbis.inventory;

import com.orbis.audit.AuditService;
import com.orbis.common.BusinessException;
import com.orbis.common.PageRequests;
import com.orbis.identity.UserDirectory;
import com.orbis.inventory.InventoryDtos.*;
import com.orbis.organization.OrganizationSettings;
import com.orbis.tenancy.TenantContext;
import java.math.BigDecimal;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The only writer of stock quantities. Every change takes a row lock on the (warehouse, product) level,
 * validates business rules, updates the level and appends a movement in the same transaction.
 */
@Service
public class StockService {
    private final StockLevelRepository levels;
    private final StockMovementRepository movements;
    private final ProductService products;
    private final WarehouseService warehouses;
    private final OrganizationSettings org;
    private final UserDirectory users;
    private final AuditService audit;
    private final JdbcTemplate jdbc;
    private final com.orbis.notification.NotificationService notifications;

    public StockService(StockLevelRepository levels, StockMovementRepository movements, ProductService products, WarehouseService warehouses,
                        OrganizationSettings org, UserDirectory users, AuditService audit, JdbcTemplate jdbc,
                        com.orbis.notification.NotificationService notifications) {
        this.levels = levels;
        this.movements = movements;
        this.products = products;
        this.warehouses = warehouses;
        this.org = org;
        this.users = users;
        this.audit = audit;
        this.jdbc = jdbc;
        this.notifications = notifications;
    }

    // ---------- operations ----------

    @PreAuthorize("hasAuthority('STOCK_ADJUST')")
    @Transactional
    public MovementView adjust(AdjustRequest r) {
        if (r.quantityDelta().signum() == 0) throw BusinessException.rule("ZERO_ADJUSTMENT", "Adjustment quantity cannot be zero");
        UUID tid = TenantContext.requireTenantId();
        StockMovement m = move(tid, r.warehouseId(), r.productId(), MovementType.ADJUSTMENT, r.quantityDelta(), BigDecimal.ZERO, null, "MANUAL", null, r.reason().trim());
        audit.record(tid, TenantContext.currentUserId(), "INVENTORY_ADJUSTED", "Product", r.productId().toString(),
                Map.of("quantity", m.getQuantityAfter().subtract(m.getQuantityDelta())), Map.of("warehouseId", r.warehouseId().toString(), "quantity", m.getQuantityAfter(), "reason", r.reason().trim()));
        return view(tid, m);
    }

    @PreAuthorize("hasAuthority('STOCK_OPERATE')")
    @Transactional
    public List<MovementView> transfer(TransferRequest r) {
        if (r.fromWarehouseId().equals(r.toWarehouseId())) throw BusinessException.rule("SAME_WAREHOUSE", "Source and destination must differ");
        UUID tid = TenantContext.requireTenantId();
        // lock both rows in a fixed order so opposing transfers cannot deadlock
        List<UUID> order = new ArrayList<>(List.of(r.fromWarehouseId(), r.toWarehouseId()));
        order.sort(Comparator.naturalOrder());
        for (UUID w : order) lockedLevel(tid, w, r.productId());
        String reason = r.reason() == null ? "Transfer" : r.reason().trim();
        StockMovement out = move(tid, r.fromWarehouseId(), r.productId(), MovementType.TRANSFER_OUT, r.quantity().negate(), BigDecimal.ZERO, null, "TRANSFER", r.toWarehouseId(), reason);
        StockMovement in = move(tid, r.toWarehouseId(), r.productId(), MovementType.TRANSFER_IN, r.quantity(), BigDecimal.ZERO, null, "TRANSFER", r.fromWarehouseId(), reason);
        return List.of(view(tid, out), view(tid, in));
    }

    @PreAuthorize("hasAuthority('STOCK_OPERATE')")
    @Transactional
    public MovementView reserve(StockOpRequest r) {
        UUID tid = TenantContext.requireTenantId();
        return view(tid, move(tid, r.warehouseId(), r.productId(), MovementType.RESERVATION, BigDecimal.ZERO, r.quantity(), null, "RESERVATION", null, r.reason()));
    }

    @PreAuthorize("hasAuthority('STOCK_OPERATE')")
    @Transactional
    public MovementView release(StockOpRequest r) {
        UUID tid = TenantContext.requireTenantId();
        return view(tid, move(tid, r.warehouseId(), r.productId(), MovementType.RELEASE, BigDecimal.ZERO, r.quantity().negate(), null, "RESERVATION", null, r.reason()));
    }

    @PreAuthorize("hasAuthority('STOCK_OPERATE')")
    @Transactional
    public MovementView consume(StockOpRequest r) {
        UUID tid = TenantContext.requireTenantId();
        BigDecimal resDelta = Boolean.TRUE.equals(r.fromReservation()) ? r.quantity().negate() : BigDecimal.ZERO;
        return view(tid, move(tid, r.warehouseId(), r.productId(), MovementType.CONSUMPTION, r.quantity().negate(), resDelta, null, "CONSUMPTION", null, r.reason()));
    }

    /** Called by goods receiving, which has already authorized the request and validated the order. */
    @Transactional
    public StockMovement receive(UUID tenantId, UUID warehouseId, UUID productId, BigDecimal quantity, BigDecimal unitCost, UUID receiptId, String note) {
        StockMovement m = move(tenantId, warehouseId, productId, MovementType.GOODS_RECEIPT, quantity, BigDecimal.ZERO, unitCost, "GOODS_RECEIPT", receiptId, note);
        products.updateCost(tenantId, productId, unitCost);
        return m;
    }

    // ---------- queries ----------

    @PreAuthorize("hasAuthority('STOCK_READ')")
    @Transactional(readOnly = true)
    public Page<StockView> stock(UUID warehouseId, UUID productId, Pageable pageable) {
        UUID tid = TenantContext.requireTenantId();
        Page<StockLevel> page = levels.search(tid, warehouseId == null ? "" : warehouseId.toString(), productId == null ? "" : productId.toString(), pageable);
        Map<UUID, Product> ps = products.byIds(tid, page.getContent().stream().map(StockLevel::getProductId).collect(Collectors.toSet()));
        Map<UUID, Warehouse> ws = warehouses.byIds(tid, page.getContent().stream().map(StockLevel::getWarehouseId).collect(Collectors.toSet()));
        return page.map(s -> {
            Product p = ps.get(s.getProductId());
            return new StockView(s.getWarehouseId(), ws.get(s.getWarehouseId()).getCode(), s.getProductId(), p.getSku(), p.getName(), p.getUnit(),
                    s.getQuantity(), s.getReserved(), s.available(), p.getUnitCost(), s.getQuantity().multiply(p.getUnitCost()).setScale(2, java.math.RoundingMode.HALF_UP),
                    p.getReorderThreshold());
        });
    }

    @PreAuthorize("hasAuthority('STOCK_READ')")
    @Transactional(readOnly = true)
    public Page<MovementView> movements(UUID warehouseId, UUID productId, MovementType type, Pageable pageable) {
        UUID tid = TenantContext.requireTenantId();
        Page<StockMovement> page = movements.search(tid, warehouseId == null ? "" : warehouseId.toString(), productId == null ? "" : productId.toString(),
                type == null ? "" : type.name(), pageable);
        return page.map(new MovementMapper(tid, page.getContent())::apply);
    }

    @Transactional(readOnly = true)
    public List<MovementView> recent(UUID tenantId) {
        List<StockMovement> list = movements.findTop20ByTenantIdOrderByCreatedAtDesc(tenantId);
        MovementMapper mapper = new MovementMapper(tenantId, list);
        return list.stream().map(mapper::apply).toList();
    }

    @Transactional(readOnly = true)
    public long movementCount(UUID tenantId, UUID productId) { return movements.countByTenantIdAndProductId(tenantId, productId); }

    // ---------- core ----------

    private StockMovement move(UUID tid, UUID warehouseId, UUID productId, MovementType type, BigDecimal qtyDelta, BigDecimal resDelta,
                               BigDecimal unitCost, String refType, UUID refId, String reason) {
        Warehouse w = warehouses.requireActive(tid, warehouseId);
        Product p = products.require(tid, productId);
        if (p.getStatus() != ProductStatus.ACTIVE && qtyDelta.signum() >= 0 && resDelta.signum() >= 0 && type != MovementType.ADJUSTMENT) {
            throw BusinessException.rule("PRODUCT_DISCONTINUED", "Product " + p.getSku() + " is discontinued");
        }
        StockLevel level = lockedLevel(tid, warehouseId, productId);
        BigDecimal newQty = level.getQuantity().add(qtyDelta);
        BigDecimal newRes = level.getReserved().add(resDelta);
        boolean allowNegative = org.allowNegativeStock(tid);

        if (newRes.signum() < 0) {
            throw BusinessException.rule("INSUFFICIENT_RESERVATION", "Only " + level.getReserved().stripTrailingZeros().toPlainString() + " reserved for " + p.getSku() + " in " + w.getCode());
        }
        if (newQty.signum() < 0 && !allowNegative) {
            throw BusinessException.rule("INSUFFICIENT_STOCK", "Insufficient stock of " + p.getSku() + " in " + w.getCode()
                    + ": on hand " + level.getQuantity().stripTrailingZeros().toPlainString() + ", requested change " + qtyDelta.stripTrailingZeros().toPlainString());
        }
        if (newRes.compareTo(newQty.max(BigDecimal.ZERO)) > 0) {
            throw BusinessException.rule("INSUFFICIENT_STOCK", "Not enough unreserved stock of " + p.getSku() + " in " + w.getCode()
                    + ": available " + level.available().stripTrailingZeros().toPlainString());
        }
        BigDecimal before = level.getQuantity();
        level.set(newQty, newRes);
        alertIfBelowThreshold(tid, p, w, before, newQty);
        return movements.save(new StockMovement(tid, warehouseId, productId, type, qtyDelta, resDelta, newQty, newRes, unitCost, refType, refId,
                reason, TenantContext.currentUserId()));
    }

    /** Reorder alerts fire once, when stock in a warehouse crosses the product threshold downwards (or runs out). */
    private void alertIfBelowThreshold(UUID tid, Product p, Warehouse w, BigDecimal before, BigDecimal after) {
        BigDecimal threshold = p.getReorderThreshold();
        boolean out = after.signum() <= 0 && before.signum() > 0;
        boolean low = after.signum() > 0 && threshold.signum() > 0 && after.compareTo(threshold) <= 0 && before.compareTo(threshold) > 0;
        if (!out && !low) return;
        String type = out ? "OUT_OF_STOCK" : "LOW_STOCK";
        String title = (out ? "Out of stock: " : "Low stock: ") + p.getSku() + " in " + w.getCode();
        String msg = p.getName() + " (" + p.getSku() + ") in warehouse " + w.getCode() + " is now " + after.stripTrailingZeros().toPlainString() + " " + p.getUnit()
                + (out ? "." : " (reorder threshold " + threshold.stripTrailingZeros().toPlainString() + ").");
        for (var role : new com.orbis.identity.Role[] {com.orbis.identity.Role.PROCUREMENT_MANAGER, com.orbis.identity.Role.WAREHOUSE_MANAGER}) {
            notifications.notifyRole(tid, role, type, title, msg, "Product", p.getId());
        }
    }

    /** Gets the level row under a write lock, creating it first if this is the first stock event for the pair. */
    private StockLevel lockedLevel(UUID tid, UUID warehouseId, UUID productId) {
        Optional<StockLevel> existing = levels.lockLevel(tid, warehouseId, productId);
        if (existing.isPresent()) return existing.get();
        warehouses.requireActive(tid, warehouseId);
        products.require(tid, productId);
        jdbc.update("""
            INSERT INTO stock_level(id, tenant_id, warehouse_id, product_id, quantity, reserved, created_at, updated_at, version)
            VALUES (?, ?, ?, ?, 0, 0, now(), now(), 0) ON CONFLICT (tenant_id, warehouse_id, product_id) DO NOTHING""",
            UUID.randomUUID(), tid, warehouseId, productId);
        return levels.lockLevel(tid, warehouseId, productId).orElseThrow();
    }

    private MovementView view(UUID tid, StockMovement m) { return new MovementMapper(tid, List.of(m)).apply(m); }

    private final class MovementMapper {
        private final Map<UUID, Product> ps;
        private final Map<UUID, Warehouse> ws;
        private final Map<UUID, String> names;

        MovementMapper(UUID tid, List<StockMovement> list) {
            ps = products.byIds(tid, list.stream().map(StockMovement::getProductId).collect(Collectors.toSet()));
            ws = warehouses.byIds(tid, list.stream().map(StockMovement::getWarehouseId).collect(Collectors.toSet()));
            names = users.names(tid, list.stream().map(StockMovement::getUserId).collect(Collectors.toSet()));
        }

        MovementView apply(StockMovement m) {
            return new MovementView(m.getId(), m.getType(), m.getWarehouseId(), ws.get(m.getWarehouseId()).getCode(), m.getProductId(), ps.get(m.getProductId()).getSku(),
                    m.getQuantityDelta(), m.getReservedDelta(), m.getQuantityAfter(), m.getReservedAfter(), m.getUnitCost(), m.getReferenceType(),
                    m.getReferenceId(), m.getReason(), m.getUserId(), names.get(m.getUserId()), m.getCreatedAt());
        }
    }
}
