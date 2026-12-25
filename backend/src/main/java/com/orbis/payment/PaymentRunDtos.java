package com.orbis.payment;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class PaymentRunDtos {
    private PaymentRunDtos() {}

    public record CreateRunRequest(@NotNull LocalDate executionDate, @NotEmpty @Size(max = 500) List<@NotNull UUID> invoiceIds) {}

    /** An approved invoice that can be put in a run, and whether its supplier can receive a transfer. */
    public record PayableView(UUID invoiceId, String number, UUID supplierId, String supplierName, String supplierInvoiceNumber, LocalDate dueDate,
                              String currency, BigDecimal grandTotal, BigDecimal credited, BigDecimal netPayable, String supplierIban, String supplierBic,
                              String inRun) {}

    public record ItemView(UUID id, UUID invoiceId, String invoiceNumber, UUID supplierId, String creditorName, String creditorIban, String creditorBic,
                           BigDecimal amount, String endToEndId, String remittance) {}

    public record RunSummary(UUID id, String number, PaymentRun.Status status, LocalDate executionDate, String currency, BigDecimal total, int itemCount,
                             Instant createdAt) {}

    public record RunView(UUID id, String number, PaymentRun.Status status, LocalDate executionDate, String currency, BigDecimal total, int itemCount,
                          String debtorName, String debtorIban, String debtorBic, UUID createdBy, String createdByName, UUID confirmedBy, String confirmedByName,
                          Instant confirmedAt, Instant exportedAt, boolean sepaAvailable, List<ItemView> items, Instant createdAt) {}
}
