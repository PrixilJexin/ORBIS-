package com.orbis.integration;

import com.orbis.common.PageRequests;
import com.orbis.common.PageResponse;
import com.orbis.invoice.InvoiceDtos.InvoiceSummary;
import com.orbis.invoice.InvoiceService;
import com.orbis.invoice.InvoiceStatus;
import com.orbis.inventory.InventoryDtos.StockView;
import com.orbis.inventory.StockService;
import com.orbis.procurement.ProcurementDtos.PurchaseOrderSummary;
import com.orbis.procurement.ProcurementDtos.PurchaseOrderView;
import com.orbis.procurement.PurchaseOrderService;
import com.orbis.procurement.PurchaseOrderStatus;
import com.orbis.supplier.SupplierDtos.SupplierView;
import com.orbis.supplier.SupplierService;
import java.util.Set;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;

/**
 * Read-only API for machine clients, authenticated with X-API-Key. It reuses the application services, so the same
 * permission checks and tenant scoping apply; the key's scopes decide what is allowed.
 */
@RestController
@RequestMapping("/api/v1/public")
public class PublicApiController {
    private final PurchaseOrderService orders;
    private final SupplierService suppliers;
    private final StockService stock;
    private final InvoiceService invoices;

    public PublicApiController(PurchaseOrderService orders, SupplierService suppliers, StockService stock, InvoiceService invoices) {
        this.orders = orders;
        this.suppliers = suppliers;
        this.stock = stock;
        this.invoices = invoices;
    }

    @GetMapping("/purchase-orders")
    PageResponse<PurchaseOrderSummary> orders(@RequestParam(required = false) String q, @RequestParam(required = false) PurchaseOrderStatus status,
                                              @RequestParam(required = false) UUID supplierId, @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return PageResponse.of(orders.list(q, status, supplierId, PageRequests.of(page, size, null, null, Set.of("createdAt"), "createdAt")));
    }

    @GetMapping("/purchase-orders/{id}") PurchaseOrderView order(@PathVariable UUID id) { return orders.get(id); }

    @GetMapping("/suppliers")
    PageResponse<SupplierView> suppliers(@RequestParam(required = false) String q, @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return PageResponse.of(suppliers.search(q, null, null, PageRequests.of(page, size, null, null, Set.of("createdAt"), "createdAt")));
    }

    @GetMapping("/inventory/stock")
    PageResponse<StockView> stock(@RequestParam(required = false) UUID warehouseId, @RequestParam(required = false) UUID productId,
                                  @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        return PageResponse.of(stock.stock(warehouseId, productId, PageRequests.of(page, size, null, null, Set.of("createdAt"), "createdAt")));
    }

    @GetMapping("/invoices")
    PageResponse<InvoiceSummary> invoices(@RequestParam(required = false) InvoiceStatus status, @RequestParam(required = false) UUID supplierId,
                                          @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return PageResponse.of(invoices.list(null, status, supplierId, null, PageRequests.of(page, size, null, null, Set.of("createdAt"), "createdAt")));
    }
}
