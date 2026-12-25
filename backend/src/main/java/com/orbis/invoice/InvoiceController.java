package com.orbis.invoice;

import com.orbis.common.PageRequests;
import com.orbis.common.PageResponse;
import com.orbis.invoice.InvoiceDtos.*;
import com.orbis.procurement.ProcurementDtos.DecisionBody;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/invoices")
public class InvoiceController {
    private static final Set<String> SORT = Set.of("createdAt", "number", "invoiceDate", "dueDate", "grandTotal", "status");
    private final InvoiceService service;

    public InvoiceController(InvoiceService service) { this.service = service; }

    @PostMapping @ResponseStatus(HttpStatus.CREATED)
    InvoiceView create(@Valid @RequestBody InvoiceRequest r) { return service.create(r); }

    @GetMapping
    PageResponse<InvoiceSummary> list(@RequestParam(required = false) String q, @RequestParam(required = false) InvoiceStatus status,
                                      @RequestParam(required = false) UUID supplierId, @RequestParam(required = false) UUID purchaseOrderId,
                                      @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size,
                                      @RequestParam(required = false) String sort, @RequestParam(required = false) String dir) {
        return PageResponse.of(service.list(q, status, supplierId, purchaseOrderId, PageRequests.of(page, size, sort, dir, SORT, "createdAt")));
    }

    @GetMapping("/{id}") InvoiceView get(@PathVariable UUID id) { return service.get(id); }

    @PutMapping("/{id}") InvoiceView update(@PathVariable UUID id, @Valid @RequestBody InvoiceRequest r) { return service.update(id, r); }

    @PostMapping("/{id}/submit") InvoiceView submit(@PathVariable UUID id) { return service.submit(id); }

    @GetMapping("/{id}/match") MatchView match(@PathVariable UUID id) { return service.match(id); }

    @PostMapping("/{id}/exceptions/{exceptionId}/override")
    InvoiceView override(@PathVariable UUID id, @PathVariable UUID exceptionId, @Valid @RequestBody OverrideRequest r) { return service.overrideException(id, exceptionId, r.note()); }

    @PostMapping("/{id}/approve")
    InvoiceView approve(@PathVariable UUID id, @Valid @RequestBody(required = false) DecisionBody b) { return service.decide(id, "approve", b == null ? null : b.comment()); }

    @PostMapping("/{id}/reject")
    InvoiceView reject(@PathVariable UUID id, @Valid @RequestBody(required = false) DecisionBody b) { return service.decide(id, "reject", b == null ? null : b.comment()); }

    @PostMapping("/{id}/pay") InvoiceView pay(@PathVariable UUID id, @Valid @RequestBody PaymentRequest r) { return service.pay(id, r); }

    @PostMapping("/{id}/cancel") InvoiceView cancel(@PathVariable UUID id) { return service.cancel(id); }

    @GetMapping("/{id}/history") List<HistoryView> history(@PathVariable UUID id) { return service.history(id); }
}
