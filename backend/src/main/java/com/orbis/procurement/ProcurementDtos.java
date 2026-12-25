package com.orbis.procurement;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class ProcurementDtos {
    private ProcurementDtos() {}

    // ----- requisitions -----
    public record RequisitionLineRequest(
        @NotBlank @Size(max = 300) String description,
        @Size(max = 64) String sku,
        @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 15, fraction = 4) BigDecimal quantity,
        @NotBlank @Size(max = 16) String unit,
        @NotNull @DecimalMin("0") @Digits(integer = 15, fraction = 4) BigDecimal estimatedUnitCost) {}

    public record RequisitionRequest(
        @NotBlank @Size(max = 100) String department,
        @NotNull Priority priority,
        @NotNull LocalDate requiredDate,
        @NotBlank @Size(max = 4000) String justification,
        @NotEmpty @Size(max = 200) List<@Valid RequisitionLineRequest> lines) {}

    public record RequisitionLineView(int lineNo, String description, String sku, BigDecimal quantity, String unit, BigDecimal estimatedUnitCost, BigDecimal lineTotal) {}

    public record RequisitionView(UUID id, String number, UUID requesterId, String requesterName, String department, Priority priority,
                                  RequisitionStatus status, LocalDate requiredDate, String justification, String currency, BigDecimal totalEstimate,
                                  String rejectionReason, List<RequisitionLineView> lines, Instant createdAt, Instant updatedAt) {}

    public record RequisitionSummary(UUID id, String number, String requesterName, String department, Priority priority, RequisitionStatus status,
                                     LocalDate requiredDate, BigDecimal totalEstimate, String currency, Instant createdAt) {}

    public record CommentRequest(@NotBlank @Size(max = 2000) String text) {}

    public record CommentView(UUID id, UUID userId, String userName, String text, Instant createdAt) {}

    public record HistoryView(String from, String to, UUID userId, String userName, String comment, Instant createdAt) {}

    public record DecisionBody(@Size(max = 2000) String comment) {}

    // ----- purchase orders -----
    public record PoLineRequest(
        @NotBlank @Size(max = 300) String description,
        @Size(max = 64) String sku,
        @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 15, fraction = 4) BigDecimal quantity,
        @NotNull @DecimalMin("0") @Digits(integer = 15, fraction = 4) BigDecimal unitPrice,
        @NotNull @DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 4) BigDecimal taxRate) {}

    /** Totals are never accepted from the client; the server computes them from the lines. */
    public record PurchaseOrderRequest(
        @NotNull UUID supplierId,
        LocalDate orderDate,
        LocalDate expectedDeliveryDate,
        @Size(max = 500) String deliveryAddress,
        @Size(max = 64) String paymentTerms,
        /** Budget the order is charged to; optional. */
        @Size(max = 100) String department,
        /** ISO currency of the order; default the organization's. */
        @Pattern(regexp = "[A-Z]{3}") String currency,
        @NotEmpty @Size(max = 200) List<@Valid PoLineRequest> lines) {}

    public record ConvertRequest(
        @NotNull UUID supplierId,
        LocalDate expectedDeliveryDate,
        @Size(max = 500) String deliveryAddress,
        @Size(max = 64) String paymentTerms,
        @NotNull @DecimalMin("0") @DecimalMax("100") BigDecimal taxRate) {}

    public record PoLineView(UUID id, int lineNo, String description, String sku, BigDecimal quantity, BigDecimal unitPrice, BigDecimal taxRate,
                             BigDecimal lineSubtotal, BigDecimal lineTax, BigDecimal lineTotal) {}

    public record PurchaseOrderView(UUID id, String number, UUID supplierId, String supplierName, UUID requisitionId, PurchaseOrderStatus status,
                                    LocalDate orderDate, LocalDate expectedDeliveryDate, String deliveryAddress, String currency, String paymentTerms,
                                    BigDecimal subtotal, BigDecimal taxTotal, BigDecimal grandTotal, UUID createdBy, Instant sentAt,
                                    List<PoLineView> lines, Instant createdAt, Instant updatedAt, String department) {}

    public record PurchaseOrderSummary(UUID id, String number, UUID supplierId, String supplierName, PurchaseOrderStatus status, LocalDate orderDate,
                                       LocalDate expectedDeliveryDate, BigDecimal grandTotal, String currency) {}

    public record SupplierPurchaseHistory(UUID supplierId, long orderCount, long openOrders, BigDecimal committedSpend, List<PurchaseOrderSummary> recentOrders) {}
}
