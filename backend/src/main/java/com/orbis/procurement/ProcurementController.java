package com.orbis.procurement;

import com.orbis.common.PageRequests;
import com.orbis.common.PageResponse;
import com.orbis.procurement.ProcurementDtos.*;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
public class ProcurementController {
    private static final Set<String> REQ_SORT = Set.of("createdAt", "number", "status", "totalEstimate", "requiredDate");
    private static final Set<String> PO_SORT = Set.of("createdAt", "number", "status", "grandTotal", "orderDate");

    private final RequisitionService requisitions;
    private final PurchaseOrderService orders;

    public ProcurementController(RequisitionService requisitions, PurchaseOrderService orders) {
        this.requisitions = requisitions;
        this.orders = orders;
    }

    // ----- requisitions -----
    @PostMapping("/requisitions") @ResponseStatus(HttpStatus.CREATED)
    RequisitionView createRequisition(@Valid @RequestBody RequisitionRequest r) { return requisitions.create(r); }

    @GetMapping("/requisitions")
    PageResponse<RequisitionSummary> listRequisitions(@RequestParam(required = false) String q, @RequestParam(required = false) RequisitionStatus status,
                                                      @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size,
                                                      @RequestParam(required = false) String sort, @RequestParam(required = false) String dir) {
        return PageResponse.of(requisitions.list(q, status, PageRequests.of(page, size, sort, dir, REQ_SORT, "createdAt")));
    }

    @GetMapping("/requisitions/{id}") RequisitionView getRequisition(@PathVariable UUID id) { return requisitions.get(id); }

    @PutMapping("/requisitions/{id}") RequisitionView updateRequisition(@PathVariable UUID id, @Valid @RequestBody RequisitionRequest r) { return requisitions.update(id, r); }

    @PostMapping("/requisitions/{id}/submit") RequisitionView submitRequisition(@PathVariable UUID id) { return requisitions.submit(id); }

    @PostMapping("/requisitions/{id}/cancel") RequisitionView cancelRequisition(@PathVariable UUID id) { return requisitions.cancel(id); }

    @PostMapping("/requisitions/{id}/approve")
    RequisitionView approveRequisition(@PathVariable UUID id, @Valid @RequestBody(required = false) DecisionBody b) { return requisitions.decide(id, "approve", b == null ? null : b.comment()); }

    @PostMapping("/requisitions/{id}/reject")
    RequisitionView rejectRequisition(@PathVariable UUID id, @Valid @RequestBody(required = false) DecisionBody b) { return requisitions.decide(id, "reject", b == null ? null : b.comment()); }

    @PostMapping("/requisitions/{id}/request-info")
    RequisitionView infoRequisition(@PathVariable UUID id, @Valid @RequestBody(required = false) DecisionBody b) { return requisitions.decide(id, "info", b == null ? null : b.comment()); }

    @PostMapping("/requisitions/{id}/convert") @ResponseStatus(HttpStatus.CREATED)
    PurchaseOrderView convert(@PathVariable UUID id, @Valid @RequestBody ConvertRequest r) { return orders.createFromRequisition(id, r); }

    @GetMapping("/requisitions/{id}/comments") List<CommentView> comments(@PathVariable UUID id) { return requisitions.comments(id); }

    @PostMapping("/requisitions/{id}/comments") @ResponseStatus(HttpStatus.CREATED)
    CommentView addComment(@PathVariable UUID id, @Valid @RequestBody CommentRequest r) { return requisitions.addComment(id, r.text()); }

    @GetMapping("/requisitions/{id}/history") List<HistoryView> requisitionHistory(@PathVariable UUID id) { return requisitions.history(id); }

    // ----- purchase orders -----
    @PostMapping("/purchase-orders") @ResponseStatus(HttpStatus.CREATED)
    PurchaseOrderView createOrder(@Valid @RequestBody PurchaseOrderRequest r) { return orders.create(r); }

    @GetMapping("/purchase-orders")
    PageResponse<PurchaseOrderSummary> listOrders(@RequestParam(required = false) String q, @RequestParam(required = false) PurchaseOrderStatus status,
                                                  @RequestParam(required = false) UUID supplierId, @RequestParam(defaultValue = "0") int page,
                                                  @RequestParam(defaultValue = "20") int size, @RequestParam(required = false) String sort,
                                                  @RequestParam(required = false) String dir) {
        return PageResponse.of(orders.list(q, status, supplierId, PageRequests.of(page, size, sort, dir, PO_SORT, "createdAt")));
    }

    @GetMapping("/purchase-orders/{id}") PurchaseOrderView getOrder(@PathVariable UUID id) { return orders.get(id); }

    @PutMapping("/purchase-orders/{id}") PurchaseOrderView updateOrder(@PathVariable UUID id, @Valid @RequestBody PurchaseOrderRequest r) { return orders.update(id, r); }

    @PostMapping("/purchase-orders/{id}/submit") PurchaseOrderView submitOrder(@PathVariable UUID id) { return orders.submit(id); }

    @PostMapping("/purchase-orders/{id}/approve")
    PurchaseOrderView approveOrder(@PathVariable UUID id, @Valid @RequestBody(required = false) DecisionBody b) { return orders.decide(id, "approve", b == null ? null : b.comment()); }

    @PostMapping("/purchase-orders/{id}/reject")
    PurchaseOrderView rejectOrder(@PathVariable UUID id, @Valid @RequestBody(required = false) DecisionBody b) { return orders.decide(id, "reject", b == null ? null : b.comment()); }

    @PostMapping("/purchase-orders/{id}/send") PurchaseOrderView sendOrder(@PathVariable UUID id) { return orders.send(id); }

    @PostMapping("/purchase-orders/{id}/cancel") PurchaseOrderView cancelOrder(@PathVariable UUID id) { return orders.cancel(id); }

    @PostMapping("/purchase-orders/{id}/close") PurchaseOrderView closeOrder(@PathVariable UUID id) { return orders.close(id); }

    @GetMapping("/purchase-orders/{id}/history") List<HistoryView> orderHistory(@PathVariable UUID id) { return orders.history(id); }

    @GetMapping("/purchase-orders/{id}/pdf")
    ResponseEntity<byte[]> pdf(@PathVariable UUID id) {
        byte[] bytes = orders.pdf(id);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"purchase-order-" + id + ".pdf\"")
                .header(HttpHeaders.CACHE_CONTROL, "no-store").body(bytes);
    }

    @GetMapping("/suppliers/{id}/purchase-history") SupplierPurchaseHistory supplierHistory(@PathVariable UUID id) { return orders.supplierHistory(id); }
}
