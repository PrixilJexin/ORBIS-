package com.orbis.invoice;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class CreditNoteDtos {
    private CreditNoteDtos() {}

    /** The tax rate is not sent: a credit line always carries the rate of the invoice line it corrects. */
    public record CreditLineRequest(
        @NotNull UUID invoiceLineId,
        @Size(max = 500) String description,
        @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 15, fraction = 4) BigDecimal quantity,
        @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 15, fraction = 4) BigDecimal unitPrice) {}

    public record CreditNoteRequest(
        @NotNull UUID invoiceId,
        @NotBlank @Size(max = 100) String supplierCreditNumber,
        @NotNull LocalDate creditDate,
        @NotNull CreditNote.Reason reason,
        @Size(max = 2000) String notes,
        @NotEmpty @Size(max = 200) List<@Valid CreditLineRequest> lines) {}

    public record DecisionRequest(@Size(max = 1000) String comment) {}

    public record SettleRequest(@NotBlank @Size(max = 100) String settlementReference, LocalDate settledAt) {}

    public record CreditLineView(UUID id, int lineNo, UUID invoiceLineId, int invoiceLineNo, String description, BigDecimal quantity, BigDecimal unitPrice,
                                 BigDecimal taxRate, BigDecimal lineSubtotal, BigDecimal lineTax, BigDecimal lineTotal) {}

    public record CreditNoteView(UUID id, String number, UUID invoiceId, String invoiceNumber, UUID supplierId, String supplierName, String supplierCreditNumber,
                                 LocalDate creditDate, CreditNote.Reason reason, String currency, BigDecimal subtotal, BigDecimal taxTotal, BigDecimal grandTotal,
                                 CreditNoteStatus status, String notes, UUID createdBy, String createdByName, UUID decidedBy, String decidedByName,
                                 String decisionComment, String settlementReference, LocalDate settledAt, List<CreditLineView> lines, Instant createdAt) {}

    public record CreditNoteSummary(UUID id, String number, UUID invoiceId, String invoiceNumber, UUID supplierId, String supplierName, String supplierCreditNumber,
                                    LocalDate creditDate, CreditNote.Reason reason, String currency, BigDecimal grandTotal, CreditNoteStatus status, Instant createdAt) {}

    /** What can still be credited per invoice line (net of tax), counting credit notes in approval, approved or settled. */
    public record CreditableLine(UUID invoiceLineId, int lineNo, String description, BigDecimal invoicedQuantity, BigDecimal unitPrice, BigDecimal taxRate,
                                 BigDecimal lineSubtotal, BigDecimal creditedSubtotal, BigDecimal remainingSubtotal) {}
}
