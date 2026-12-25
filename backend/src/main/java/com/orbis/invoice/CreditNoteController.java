package com.orbis.invoice;

import com.orbis.common.PageRequests;
import com.orbis.common.PageResponse;
import com.orbis.invoice.CreditNoteDtos.*;
import com.orbis.invoice.InvoiceDtos.HistoryView;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
public class CreditNoteController {
    private static final Set<String> SORT = Set.of("createdAt", "number", "creditDate", "grandTotal", "status");
    private final CreditNoteService service;

    public CreditNoteController(CreditNoteService service) { this.service = service; }

    @PostMapping("/api/v1/credit-notes") @ResponseStatus(HttpStatus.CREATED)
    CreditNoteView create(@Valid @RequestBody CreditNoteRequest r) { return service.create(r); }

    @GetMapping("/api/v1/credit-notes")
    PageResponse<CreditNoteSummary> list(@RequestParam(required = false) String q, @RequestParam(required = false) CreditNoteStatus status,
                                         @RequestParam(required = false) UUID supplierId, @RequestParam(required = false) UUID invoiceId,
                                         @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size,
                                         @RequestParam(required = false) String sort, @RequestParam(required = false) String dir) {
        return PageResponse.of(service.list(q, status, supplierId, invoiceId, PageRequests.of(page, size, sort, dir, SORT, "createdAt")));
    }

    @GetMapping("/api/v1/credit-notes/{id}") CreditNoteView get(@PathVariable UUID id) { return service.get(id); }

    @PutMapping("/api/v1/credit-notes/{id}") CreditNoteView update(@PathVariable UUID id, @Valid @RequestBody CreditNoteRequest r) { return service.update(id, r); }

    @PostMapping("/api/v1/credit-notes/{id}/submit") CreditNoteView submit(@PathVariable UUID id) { return service.submit(id); }

    @PostMapping("/api/v1/credit-notes/{id}/approve")
    CreditNoteView approve(@PathVariable UUID id, @Valid @RequestBody(required = false) DecisionRequest b) { return service.decide(id, true, b == null ? null : b.comment()); }

    @PostMapping("/api/v1/credit-notes/{id}/reject")
    CreditNoteView reject(@PathVariable UUID id, @Valid @RequestBody(required = false) DecisionRequest b) { return service.decide(id, false, b == null ? null : b.comment()); }

    @PostMapping("/api/v1/credit-notes/{id}/settle") CreditNoteView settle(@PathVariable UUID id, @Valid @RequestBody SettleRequest r) { return service.settle(id, r); }

    @PostMapping("/api/v1/credit-notes/{id}/cancel") CreditNoteView cancel(@PathVariable UUID id) { return service.cancel(id); }

    @GetMapping("/api/v1/credit-notes/{id}/history") List<HistoryView> history(@PathVariable UUID id) { return service.history(id); }

    @GetMapping("/api/v1/invoices/{id}/credit-notes") List<CreditNoteSummary> forInvoice(@PathVariable UUID id) { return service.forInvoice(id); }

    @GetMapping("/api/v1/invoices/{id}/creditable") List<CreditableLine> creditable(@PathVariable UUID id) { return service.creditable(id); }
}
