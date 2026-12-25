package com.orbis.invoice;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class InvoiceDtos {
    private InvoiceDtos() {}

    public record LineRequest(
        /** The order line invoiced; leave out on an invoice without a purchase order. */
        UUID poLineId,
        /** Spend category, required on an invoice without a purchase order (e.g. "Utilities", "Software subscriptions"). */
        @Size(max = 100) String category,
        @Size(max = 500) String description,
        @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 15, fraction = 4) BigDecimal quantity,
        @NotNull @DecimalMin("0") @Digits(integer = 15, fraction = 4) BigDecimal unitPrice,
        @NotNull @DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 2) BigDecimal taxRate) {}

    public record InvoiceRequest(
        /** Leave out for an invoice without a purchase order; then supplierId is required. */
        UUID purchaseOrderId,
        UUID supplierId,
        /** Only for an invoice without a purchase order; defaults to the organization's currency. */
        @Pattern(regexp = "[A-Z]{3}") String currency,
        /** Only for an invoice without a purchase order: the budget it is charged to. */
        @Size(max = 100) String department,
        @NotBlank @Size(max = 100) String supplierInvoiceNumber,
        @NotNull LocalDate invoiceDate,
        @NotNull LocalDate dueDate,
        @DecimalMin("0") @Digits(integer = 17, fraction = 2) BigDecimal declaredTotal,
        @Size(max = 1000) String notes,
        @NotEmpty @Size(max = 200) List<@Valid LineRequest> lines) {}

    public record OverrideRequest(@NotBlank @Size(min = 5, max = 500) String note) {}

    public record PaymentRequest(@NotBlank @Size(max = 100) String paymentReference, LocalDate paidAt) {}

    public record LineView(UUID id, int lineNo, UUID poLineId, Integer poLineNo, String sku, String category, String description, BigDecimal quantity, BigDecimal unitPrice,
                           BigDecimal taxRate, BigDecimal lineSubtotal, BigDecimal lineTax, BigDecimal lineTotal) {}

    public record ExceptionView(UUID id, String code, UUID poLineId, String message, ExceptionStatus status, UUID resolvedBy, String resolvedByName,
                                String resolutionNote, Instant resolvedAt) {}

    public record InvoiceView(UUID id, String number, UUID supplierId, String supplierName, UUID purchaseOrderId, String purchaseOrderNumber,
                              String supplierInvoiceNumber, LocalDate invoiceDate, LocalDate dueDate, String currency, BigDecimal subtotal, BigDecimal taxTotal,
                              BigDecimal grandTotal, BigDecimal declaredTotal, InvoiceStatus status, String notes, UUID createdBy, String createdByName,
                              String paymentReference, LocalDate paidAt, BigDecimal creditedTotal, BigDecimal netPayable, long openExceptions, List<LineView> lines, List<ExceptionView> exceptions,
                              Instant createdAt, String department) {}

    public record InvoiceSummary(UUID id, String number, UUID supplierId, String supplierName, String purchaseOrderNumber, String supplierInvoiceNumber,
                                 LocalDate invoiceDate, LocalDate dueDate, String currency, BigDecimal grandTotal, InvoiceStatus status, Instant createdAt) {}

    /** One row of the three-way comparison: what was ordered, what was received, what is invoiced. */
    public record MatchLine(UUID poLineId, int poLineNo, String sku, String description, BigDecimal orderedQuantity, BigDecimal receivedQuantity,
                            BigDecimal invoicedByOthers, BigDecimal invoicedQuantity, BigDecimal poUnitPrice, BigDecimal invoiceUnitPrice,
                            BigDecimal priceVariancePercent, boolean priceWithinTolerance, BigDecimal poTaxRate, BigDecimal invoiceTaxRate) {}

    public record MatchView(UUID invoiceId, BigDecimal priceTolerancePercent, BigDecimal computedTotal, BigDecimal declaredTotal, boolean matched,
                            List<MatchLine> lines, List<ExceptionView> exceptions) {}

    public record HistoryView(String from, String to, UUID userId, String userName, String comment, Instant createdAt) {}
}
