package com.orbis.supplier;

import com.orbis.audit.AuditService;
import com.orbis.common.*;
import com.orbis.supplier.SupplierDtos.*;
import com.orbis.tenancy.TenantContext;
import java.util.*;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SupplierService {
    private final SupplierRepository suppliers;
    private final DocumentNumbers numbers;
    private final AuditService audit;
    private final List<SupplierUsage> usages;

    public SupplierService(SupplierRepository suppliers, DocumentNumbers numbers, AuditService audit, List<SupplierUsage> usages) {
        this.suppliers = suppliers;
        this.numbers = numbers;
        this.audit = audit;
        this.usages = usages;
    }

    /** Authorization gate for bulk import, which also covers dry runs that never reach create(). */
    @PreAuthorize("hasAuthority('SUPPLIER_WRITE')")
    public void assertCanWrite() {}

    @PreAuthorize("hasAuthority('SUPPLIER_WRITE')")
    @Transactional
    public SupplierView create(SupplierRequest r) {
        UUID tid = TenantContext.requireTenantId();
        String code = r.code() == null || r.code().isBlank() ? numbers.plain(tid, "SUP") : r.code().toUpperCase();
        if (suppliers.existsByTenantIdAndCodeIgnoreCase(tid, code)) throw BusinessException.conflict("SUPPLIER_CODE_TAKEN", "Supplier code already in use");
        Supplier s = new Supplier(tid, code);
        s.apply(r);
        suppliers.save(s);
        audit.record(tid, TenantContext.currentUserId(), "SUPPLIER_CREATED", "Supplier", s.getId(), null, snapshot(s));
        return SupplierView.of(s);
    }

    @PreAuthorize("hasAuthority('SUPPLIER_WRITE')")
    @Transactional
    public SupplierView update(UUID id, SupplierRequest r) {
        Supplier s = load(id);
        if (s.getStatus() == SupplierStatus.ARCHIVED) throw BusinessException.rule("SUPPLIER_ARCHIVED", "Archived suppliers cannot be modified");
        UUID tid = s.getTenantId();
        if (r.code() != null && !r.code().isBlank() && !r.code().equalsIgnoreCase(s.getCode())) {
            throw BusinessException.rule("SUPPLIER_CODE_IMMUTABLE", "Supplier code cannot be changed");
        }
        Map<String, Object> before = snapshot(s);
        boolean bankChanged = !Objects.equals(s.getBankAccountRef(), r.bankAccountRef());
        s.apply(r);
        Map<String, Object> after = snapshot(s);
        after.put("bankAccountChanged", bankChanged);
        audit.record(tid, TenantContext.currentUserId(), "SUPPLIER_UPDATED", "Supplier", id, before, after);
        return SupplierView.of(s);
    }

    @PreAuthorize("hasAuthority('SUPPLIER_WRITE')")
    @Transactional
    public SupplierView changeStatus(UUID id, SupplierStatus status) {
        if (status == SupplierStatus.ARCHIVED) throw BusinessException.rule("USE_ARCHIVE", "Use the archive operation");
        Supplier s = load(id);
        if (s.getStatus() == SupplierStatus.ARCHIVED) throw BusinessException.rule("SUPPLIER_ARCHIVED", "Archived suppliers cannot be reactivated");
        SupplierStatus old = s.getStatus();
        s.setStatus(status);
        audit.record(s.getTenantId(), TenantContext.currentUserId(), "SUPPLIER_STATUS_CHANGED", "Supplier", id,
                Map.of("status", old.name()), Map.of("status", status.name()));
        return SupplierView.of(s);
    }

    @PreAuthorize("hasAuthority('SUPPLIER_WRITE')")
    @Transactional
    public SupplierView archive(UUID id) {
        Supplier s = load(id);
        if (s.getStatus() == SupplierStatus.ARCHIVED) return SupplierView.of(s);
        long open = usages.stream().mapToLong(u -> u.openOrderCount(s.getTenantId(), id)).sum();
        if (open > 0) throw BusinessException.rule("SUPPLIER_HAS_OPEN_ORDERS", "Supplier has " + open + " open purchase order(s)");
        SupplierStatus old = s.getStatus();
        s.archive();
        audit.record(s.getTenantId(), TenantContext.currentUserId(), "SUPPLIER_ARCHIVED", "Supplier", id, Map.of("status", old.name()), Map.of("status", "ARCHIVED"));
        return SupplierView.of(s);
    }

    /** Physical deletion is only possible for suppliers without any transaction history. */
    @PreAuthorize("hasAuthority('SUPPLIER_WRITE')")
    @Transactional
    public void delete(UUID id) {
        Supplier s = load(id);
        if (usages.stream().anyMatch(u -> u.orderCount(s.getTenantId(), id) > 0)) {
            throw BusinessException.conflict("SUPPLIER_HAS_HISTORY", "Supplier has transactions; archive it instead");
        }
        suppliers.deleteScoped(id, s.getTenantId());
        audit.record(s.getTenantId(), TenantContext.currentUserId(), "SUPPLIER_DELETED", "Supplier", id, snapshot(s), null);
    }

    @PreAuthorize("hasAuthority('SUPPLIER_READ')")
    @Transactional(readOnly = true)
    public SupplierView get(UUID id) { return SupplierView.of(load(id)); }

    @PreAuthorize("hasAuthority('SUPPLIER_READ')")
    @Transactional(readOnly = true)
    public Page<SupplierView> search(String q, SupplierStatus status, String category, Pageable pageable) {
        return suppliers.search(TenantContext.requireTenantId(), PageRequests.like(q), status == null ? "" : status.name(),
                category == null ? "" : category, pageable).map(SupplierView::of);
    }

    // ---- internal API for other modules (callers authorize their own use case) ----

    @Transactional(readOnly = true)
    public SupplierRef require(UUID id) {
        Supplier s = load(id);
        return new SupplierRef(s.getId(), s.getCode(), s.getLegalName(), s.getPaymentTerms(), s.getAddress(), s.getVatId(), s.getStatus());
    }

    /** Supplier that may be used on new orders: must exist in this tenant and be ACTIVE. */
    @Transactional(readOnly = true)
    public SupplierRef requireActive(UUID id) {
        SupplierRef s = require(id);
        if (s.status() != SupplierStatus.ACTIVE) throw BusinessException.rule("SUPPLIER_NOT_ACTIVE", "Supplier " + s.code() + " is " + s.status());
        return s;
    }

    @Transactional(readOnly = true)
    public Map<UUID, String> names(Collection<UUID> ids) {
        Map<UUID, String> out = new HashMap<>();
        if (!ids.isEmpty()) suppliers.findByTenantIdAndIdIn(TenantContext.requireTenantId(), ids).forEach(s -> out.put(s.getId(), s.getLegalName()));
        return out;
    }

    @Transactional(readOnly = true)
    public Map<UUID, SupplierDtos.SupplierBank> bankDetails(Collection<UUID> ids) {
        Map<UUID, SupplierDtos.SupplierBank> out = new HashMap<>();
        if (!ids.isEmpty()) suppliers.findByTenantIdAndIdIn(TenantContext.requireTenantId(), ids)
                .forEach(s -> out.put(s.getId(), new SupplierDtos.SupplierBank(s.getId(), s.getCode(), s.getLegalName(), s.getIban(), s.getBic())));
        return out;
    }

    private Supplier load(UUID id) {
        return suppliers.findByIdAndTenantId(id, TenantContext.requireTenantId()).orElseThrow(() -> BusinessException.notFound("Supplier"));
    }

    private static Map<String, Object> snapshot(Supplier s) {
        var m = new LinkedHashMap<String, Object>();
        m.put("code", s.getCode());
        m.put("legalName", s.getLegalName());
        m.put("tradingName", s.getTradingName());
        m.put("email", s.getEmail());
        m.put("country", s.getCountry());
        m.put("vatId", s.getVatId());
        m.put("paymentTerms", s.getPaymentTerms());
        m.put("iban", s.getIban());
        m.put("bic", s.getBic());
        m.put("category", s.getCategory());
        m.put("status", s.getStatus().name());
        return m;
    }
}
