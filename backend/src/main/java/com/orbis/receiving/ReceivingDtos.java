package com.orbis.receiving;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class ReceivingDtos {
    private ReceivingDtos() {}

    public record ReceiptLineRequest(
        @NotNull UUID poLineId,
        @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 15, fraction = 4) BigDecimal receivedQuantity,
        @NotNull @DecimalMin("0") @Digits(integer = 15, fraction = 4) BigDecimal damagedQuantity,
        @NotNull @DecimalMin("0") @Digits(integer = 15, fraction = 4) BigDecimal rejectedQuantity) {}

    public record ReceiptRequest(
        @NotNull UUID purchaseOrderId,
        @NotNull UUID warehouseId,
        @NotBlank @Size(max = 100) String deliveryNote,
        LocalDate receiptDate,
        @Size(max = 1000) String notes,
        @NotEmpty @Size(max = 200) List<@Valid ReceiptLineRequest> lines) {}

    public record ReceiptLineView(int lineNo, UUID poLineId, UUID productId, String sku, String description,
                                  BigDecimal receivedQuantity, BigDecimal damagedQuantity, BigDecimal rejectedQuantity, BigDecimal acceptedQuantity) {}

    public record ReceiptView(UUID id, String number, UUID purchaseOrderId, String purchaseOrderNumber, UUID warehouseId, String warehouseCode,
                              String deliveryNote, LocalDate receiptDate, String notes, UUID receivedBy, String receivedByName,
                              String purchaseOrderStatus, List<ReceiptLineView> lines, Instant createdAt) {}

    public record ReceiptSummary(UUID id, String number, UUID purchaseOrderId, String deliveryNote, LocalDate receiptDate, Instant createdAt) {}

    public record ExpectedLine(UUID poLineId, int lineNo, String sku, String description, BigDecimal ordered, BigDecimal received, BigDecimal remaining) {}

    public record ExpectedItems(UUID purchaseOrderId, String number, String status, boolean receivable, List<ExpectedLine> lines) {}
}
