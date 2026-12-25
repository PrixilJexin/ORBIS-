package com.orbis.payment;

import com.orbis.common.PageRequests;
import com.orbis.common.PageResponse;
import com.orbis.payment.PaymentRunDtos.*;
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
@RequestMapping("/api/v1/payment-runs")
public class PaymentRunController {
    private static final Set<String> SORT = Set.of("createdAt", "number", "executionDate", "total", "status");
    private final PaymentRunService service;

    public PaymentRunController(PaymentRunService service) { this.service = service; }

    @GetMapping("/payable") List<PayableView> payable() { return service.payable(); }

    @PostMapping @ResponseStatus(HttpStatus.CREATED) RunView create(@Valid @RequestBody CreateRunRequest r) { return service.create(r); }

    @GetMapping
    PageResponse<RunSummary> list(@RequestParam(required = false) PaymentRun.Status status, @RequestParam(defaultValue = "0") int page,
                                  @RequestParam(defaultValue = "20") int size, @RequestParam(required = false) String sort, @RequestParam(required = false) String dir) {
        return PageResponse.of(service.list(status, PageRequests.of(page, size, sort, dir, SORT, "createdAt")));
    }

    @GetMapping("/{id}") RunView get(@PathVariable UUID id) { return service.get(id); }

    @PostMapping("/{id}/confirm") RunView confirm(@PathVariable UUID id) { return service.confirm(id); }

    @PostMapping("/{id}/cancel") RunView cancel(@PathVariable UUID id) { return service.cancel(id); }

    @GetMapping("/{id}/sepa.xml") ResponseEntity<byte[]> sepa(@PathVariable UUID id) { return file(service.sepa(id)); }

    @GetMapping("/{id}/payments.csv") ResponseEntity<byte[]> csv(@PathVariable UUID id) { return file(service.csv(id)); }

    private static ResponseEntity<byte[]> file(PaymentRunService.BankFile f) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + f.filename() + "\"")
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(MediaType.parseMediaType(f.contentType()))
                .body(f.content());
    }
}
