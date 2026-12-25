package com.orbis.inventory;

import com.orbis.audit.AuditService;
import com.orbis.common.BusinessException;
import com.orbis.common.PageRequests;
import com.orbis.inventory.InventoryDtos.*;
import com.orbis.supplier.SupplierService;
import com.orbis.tenancy.TenantContext;
import java.util.*;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProductService {
    private final ProductRepository products;
    private final SupplierService suppliers;
    private final AuditService audit;

    public ProductService(ProductRepository products, SupplierService suppliers, AuditService audit) {
        this.products = products;
        this.suppliers = suppliers;
        this.audit = audit;
    }

    /** Authorization gate for bulk import, which also covers dry runs that never reach create(). */
    @PreAuthorize("hasAuthority('PRODUCT_WRITE')")
    public void assertCanWrite() {}

    @PreAuthorize("hasAuthority('PRODUCT_WRITE')")
    @Transactional
    public ProductView create(ProductRequest r) {
        UUID tid = TenantContext.requireTenantId();
        String sku = r.sku().trim().toUpperCase();
        if (products.findByTenantIdAndSkuIgnoreCase(tid, sku).isPresent()) throw BusinessException.conflict("SKU_TAKEN", "SKU already exists");
        checkBarcode(tid, r.barcode(), null);
        Product p = new Product(tid, sku);
        p.apply(r, supplierId(r));
        products.save(p);
        audit.record(tid, TenantContext.currentUserId(), "PRODUCT_CREATED", "Product", p.getId(), null, Map.of("sku", sku, "name", p.getName()));
        return ProductView.of(p);
    }

    @PreAuthorize("hasAuthority('PRODUCT_WRITE')")
    @Transactional
    public ProductView update(UUID id, ProductRequest r) {
        Product p = load(id);
        if (!p.getSku().equalsIgnoreCase(r.sku().trim())) throw BusinessException.rule("SKU_IMMUTABLE", "SKU cannot be changed");
        checkBarcode(p.getTenantId(), r.barcode(), id);
        Map<String, Object> before = Map.of("name", p.getName(), "reorderThreshold", p.getReorderThreshold(), "unitCost", p.getUnitCost());
        p.apply(r, supplierId(r));
        audit.record(p.getTenantId(), TenantContext.currentUserId(), "PRODUCT_UPDATED", "Product", id, before,
                Map.of("name", p.getName(), "reorderThreshold", p.getReorderThreshold(), "unitCost", p.getUnitCost()));
        return ProductView.of(p);
    }

    @PreAuthorize("hasAuthority('PRODUCT_WRITE')")
    @Transactional
    public ProductView changeStatus(UUID id, ProductStatus status) {
        Product p = load(id);
        ProductStatus old = p.getStatus();
        p.setStatus(status);
        audit.record(p.getTenantId(), TenantContext.currentUserId(), "PRODUCT_STATUS_CHANGED", "Product", id, Map.of("status", old.name()), Map.of("status", status.name()));
        return ProductView.of(p);
    }

    @PreAuthorize("hasAuthority('PRODUCT_READ')")
    @Transactional(readOnly = true)
    public ProductView get(UUID id) { return ProductView.of(load(id)); }

    @PreAuthorize("hasAuthority('PRODUCT_READ')")
    @Transactional(readOnly = true)
    public Page<ProductView> search(String q, String category, ProductStatus status, Pageable pageable) {
        return products.search(TenantContext.requireTenantId(), PageRequests.like(q), category == null ? "" : category,
                status == null ? "" : status.name(), pageable).map(ProductView::of);
    }

    // ---------- internal API ----------

    @Transactional(readOnly = true)
    public Product require(UUID tenantId, UUID id) {
        return products.findByIdAndTenantId(id, tenantId).orElseThrow(() -> BusinessException.notFound("Product"));
    }

    @Transactional(readOnly = true)
    public Optional<ProductRef> findBySku(String sku) {
        if (sku == null || sku.isBlank()) return Optional.empty();
        return products.findByTenantIdAndSkuIgnoreCase(TenantContext.requireTenantId(), sku.trim())
                .map(p -> new ProductRef(p.getId(), p.getSku(), p.getName(), p.getStatus()));
    }

    @Transactional(readOnly = true)
    public Map<UUID, Product> byIds(UUID tenantId, Collection<UUID> ids) {
        Map<UUID, Product> out = new HashMap<>();
        if (!ids.isEmpty()) products.findByTenantIdAndIdIn(tenantId, ids).forEach(p -> out.put(p.getId(), p));
        return out;
    }

    @Transactional
    public void updateCost(UUID tenantId, UUID productId, java.math.BigDecimal cost) {
        require(tenantId, productId).setUnitCost(cost);
    }

    private Product load(UUID id) { return require(TenantContext.requireTenantId(), id); }

    private UUID supplierId(ProductRequest r) {
        return r.preferredSupplierId() == null ? null : suppliers.require(r.preferredSupplierId()).id();
    }

    private void checkBarcode(UUID tid, String barcode, UUID selfId) {
        if (barcode == null || barcode.isBlank()) return;
        products.findByTenantIdAndBarcode(tid, barcode.trim()).filter(p -> !p.getId().equals(selfId))
                .ifPresent(p -> { throw BusinessException.conflict("BARCODE_TAKEN", "Barcode already assigned to " + p.getSku()); });
    }
}
