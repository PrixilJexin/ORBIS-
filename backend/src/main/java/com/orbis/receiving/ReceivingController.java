package com.orbis.receiving;

import com.orbis.common.PageRequests;
import com.orbis.common.PageResponse;
import com.orbis.receiving.ReceivingDtos.*;
import jakarta.validation.Valid;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/goods-receipts")
public class ReceivingController {
    private static final Set<String> SORT = Set.of("createdAt", "number", "receiptDate");
    private final GoodsReceiptService service;

    public ReceivingController(GoodsReceiptService service) { this.service = service; }

    @PostMapping @ResponseStatus(HttpStatus.CREATED)
    ReceiptView receive(@Valid @RequestBody ReceiptRequest r) { return service.receive(r); }

    @GetMapping
    PageResponse<ReceiptSummary> list(@RequestParam(required = false) UUID purchaseOrderId, @RequestParam(required = false) UUID warehouseId,
                                      @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size,
                                      @RequestParam(required = false) String sort, @RequestParam(required = false) String dir) {
        return PageResponse.of(service.list(purchaseOrderId, warehouseId, PageRequests.of(page, size, sort, dir, SORT, "createdAt")));
    }

    @GetMapping("/{id}") ReceiptView get(@PathVariable UUID id) { return service.get(id); }

    /** The expected items of a purchase order: ordered, already received and remaining per line. */
    @GetMapping("/expected/{purchaseOrderId}") ExpectedItems expected(@PathVariable UUID purchaseOrderId) { return service.expected(purchaseOrderId); }
}
