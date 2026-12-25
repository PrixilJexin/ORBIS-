package com.orbis.payment;

import com.orbis.audit.AuditService;
import com.orbis.common.BusinessException;
import com.orbis.common.Csv;
import com.orbis.common.DocumentNumbers;
import com.orbis.identity.UserDirectory;
import com.orbis.invoice.InvoiceService;
import com.orbis.invoice.InvoiceService.Payable;
import com.orbis.invoice.InvoiceStatus;
import com.orbis.organization.OrganizationSettings;
import com.orbis.payment.PaymentRunDtos.*;
import com.orbis.supplier.SupplierDtos.SupplierBank;
import com.orbis.supplier.SupplierService;
import com.orbis.tenancy.TenantContext;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Payment runs: finance puts approved invoices (at what is still owed after credit notes) into a run, downloads the bank file,
 * uploads it to the bank and then confirms the run, which marks the invoices paid. ORBIS never talks to the bank itself.
 */
@Service
public class PaymentRunService {
    private final PaymentRunRepository runs;
    private final InvoiceService invoices;
    private final SupplierService suppliers;
    private final OrganizationSettings org;
    private final DocumentNumbers numbers;
    private final UserDirectory users;
    private final AuditService audit;

    public PaymentRunService(PaymentRunRepository runs, InvoiceService invoices, SupplierService suppliers, OrganizationSettings org,
                             DocumentNumbers numbers, UserDirectory users, AuditService audit) {
        this.runs = runs;
        this.invoices = invoices;
        this.suppliers = suppliers;
        this.org = org;
        this.numbers = numbers;
        this.users = users;
        this.audit = audit;
    }

    /** Approved invoices, oldest due first, with the run they are already in, if any. */
    @PreAuthorize("hasAuthority('INVOICE_PAY')")
    @Transactional(readOnly = true)
    public List<PayableView> payable() {
        UUID tid = TenantContext.requireTenantId();
        List<Payable> list = invoices.approvedInvoices();
        Map<UUID, SupplierBank> banks = suppliers.bankDetails(list.stream().map(Payable::supplierId).collect(Collectors.toSet()));
        Map<UUID, String> inRun = inRuns(tid, list.stream().map(Payable::id).toList());
        return list.stream().map(p -> {
            SupplierBank b = banks.get(p.supplierId());
            return new PayableView(p.id(), p.number(), p.supplierId(), b == null ? null : b.legalName(), p.supplierInvoiceNumber(), p.dueDate(), p.currency(),
                    p.grandTotal(), p.credited(), p.netPayable(), b == null ? null : b.iban(), b == null ? null : b.bic(), inRun.get(p.id()));
        }).toList();
    }

    @PreAuthorize("hasAuthority('INVOICE_PAY')")
    @Transactional
    public RunView create(CreateRunRequest r) {
        UUID tid = TenantContext.requireTenantId();
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        if (r.executionDate().isBefore(today)) throw BusinessException.rule("EXECUTION_DATE_IN_PAST", "The execution date cannot be in the past");
        if (r.executionDate().isAfter(today.plusYears(1))) throw BusinessException.rule("EXECUTION_DATE_TOO_FAR", "The execution date can be at most one year ahead");
        Set<UUID> ids = new LinkedHashSet<>(r.invoiceIds());
        if (ids.size() != r.invoiceIds().size()) throw BusinessException.rule("DUPLICATE_INVOICE", "An invoice is listed twice");
        OrganizationSettings.Debtor debtor = org.debtor(tid);
        if (debtor.iban() == null) {
            throw BusinessException.rule("ORG_BANK_ACCOUNT_MISSING", "Enter the organization's bank account (IBAN) in Settings before creating a payment run");
        }

        List<Payable> payables = invoices.lockForPayment(ids);
        TreeSet<String> currencies = new TreeSet<>();
        for (Payable p : payables) {
            if (p.status() != InvoiceStatus.APPROVED) throw BusinessException.conflict("NOT_PAYABLE", "Invoice " + p.number() + " is " + p.status() + "; only approved invoices can be paid");
            if (p.netPayable().signum() <= 0) throw BusinessException.rule("NOTHING_TO_PAY", "Invoice " + p.number() + " is fully credited; nothing is left to pay");
            currencies.add(p.currency());
        }
        if (currencies.size() > 1) throw BusinessException.rule("MIXED_CURRENCIES", "A payment run is in one currency; the selection has " + String.join(", ", currencies));
        Map<UUID, String> taken = inRuns(tid, ids);
        if (!taken.isEmpty()) {
            String which = payables.stream().filter(p -> taken.containsKey(p.id())).map(p -> p.number() + " (" + taken.get(p.id()) + ")").collect(Collectors.joining(", "));
            throw BusinessException.conflict("INVOICE_IN_OTHER_RUN", "Already in a payment run: " + which);
        }
        Map<UUID, SupplierBank> banks = suppliers.bankDetails(payables.stream().map(Payable::supplierId).collect(Collectors.toSet()));
        String missing = banks.values().stream().filter(b -> b.iban() == null).map(SupplierBank::code).sorted().collect(Collectors.joining(", "));
        if (!missing.isEmpty()) throw BusinessException.rule("SUPPLIER_IBAN_MISSING", "These suppliers have no IBAN: " + missing);

        PaymentRun run = new PaymentRun(tid, numbers.yearly(tid, "PAY"), r.executionDate(), currencies.first(), debtor.name(), debtor.iban(), debtor.bic(),
                TenantContext.currentUserId());
        for (Payable p : payables) {
            SupplierBank b = banks.get(p.supplierId());
            String remittance = "Invoice " + p.supplierInvoiceNumber() + " / " + p.number();
            run.add(new PaymentRunItem(run, p.id(), p.supplierId(), p.netPayable(), p.number(), remittance.length() > 140 ? remittance.substring(0, 140) : remittance,
                    b.legalName(), b.iban(), b.bic()));
        }
        runs.save(run);
        audit.record(tid, TenantContext.currentUserId(), "PAYMENT_RUN_CREATED", "PaymentRun", run.getId(), null,
                Map.of("number", run.getNumber(), "invoices", run.getItemCount(), "total", run.getTotal(), "currency", run.getCurrency(), "executionDate", run.getExecutionDate().toString()));
        return view(run);
    }

    /** The bank has accepted the file: every invoice of the run becomes paid, on the execution date, with the run number as reference. */
    @PreAuthorize("hasAuthority('INVOICE_PAY')")
    @Transactional
    public RunView confirm(UUID id) {
        UUID tid = TenantContext.requireTenantId();
        PaymentRun run = load(id);
        run.requireDraft();
        if (run.getCreatedBy().equals(TenantContext.currentUserId()) && org.segregationOfDuties(tid)) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "SEGREGATION_OF_DUTIES", "A payment run must be confirmed by someone other than the person who created it");
        }
        Map<UUID, Payable> now = invoices.lockForPayment(run.getItems().stream().map(PaymentRunItem::getInvoiceId).toList()).stream()
                .collect(Collectors.toMap(Payable::id, p -> p));
        for (PaymentRunItem i : run.getItems()) {
            Payable p = now.get(i.getInvoiceId());
            if (p.status() != InvoiceStatus.APPROVED || p.netPayable().compareTo(i.getAmount()) != 0) {
                throw BusinessException.conflict("RUN_OUT_OF_DATE", "Invoice " + p.number() + " changed since the run was created (now " + p.status() + ", "
                        + p.netPayable().toPlainString() + " owed); cancel this run and create a new one");
            }
        }
        for (PaymentRunItem i : run.getItems()) invoices.markPaidByRun(i.getInvoiceId(), run.getNumber(), run.getExecutionDate());
        run.confirm(TenantContext.currentUserId());
        audit.record(tid, TenantContext.currentUserId(), "PAYMENT_RUN_CONFIRMED", "PaymentRun", run.getId(), Map.of("status", "DRAFT"),
                Map.of("status", "CONFIRMED", "invoices", run.getItemCount(), "total", run.getTotal()));
        return view(run);
    }

    @PreAuthorize("hasAuthority('INVOICE_PAY')")
    @Transactional
    public RunView cancel(UUID id) {
        PaymentRun run = load(id);
        run.cancel();
        audit.record(run.getTenantId(), TenantContext.currentUserId(), "PAYMENT_RUN_CANCELLED", "PaymentRun", run.getId(), Map.of("status", "DRAFT"), Map.of("status", "CANCELLED"));
        return view(run);
    }

    @PreAuthorize("hasAuthority('INVOICE_PAY')")
    @Transactional(readOnly = true)
    public RunView get(UUID id) { return view(load(id)); }

    @PreAuthorize("hasAuthority('INVOICE_PAY')")
    @Transactional(readOnly = true)
    public Page<RunSummary> list(PaymentRun.Status status, Pageable pageable) {
        return runs.search(TenantContext.requireTenantId(), status == null ? "" : status.name(), pageable)
                .map(r -> new RunSummary(r.getId(), r.getNumber(), r.getStatus(), r.getExecutionDate(), r.getCurrency(), r.getTotal(), r.getItemCount(), r.getCreatedAt()));
    }

    public record BankFile(String filename, String contentType, byte[] content) {}

    /** pain.001.001.09 for upload to any SEPA bank; EUR only. */
    @PreAuthorize("hasAuthority('INVOICE_PAY')")
    @Transactional
    public BankFile sepa(UUID id) {
        PaymentRun run = exportable(id);
        if (!"EUR".equals(run.getCurrency())) throw BusinessException.rule("SEPA_REQUIRES_EUR", "SEPA transfers are in euro; download the CSV for a " + run.getCurrency() + " run");
        byte[] xml = SepaWriter.write(run);
        exported(run, "SEPA");
        return new BankFile(run.getNumber() + ".xml", "application/xml", xml);
    }

    /** The same payments as a CSV, for banks without SEPA upload or for review. */
    @PreAuthorize("hasAuthority('INVOICE_PAY')")
    @Transactional
    public BankFile csv(UUID id) {
        PaymentRun run = exportable(id);
        List<List<Object>> rows = new ArrayList<>();
        for (PaymentRunItem i : run.getItems()) {
            rows.add(Arrays.asList(run.getNumber(), run.getExecutionDate().toString(), i.getEndToEndId(), i.getCreditorName(), i.getCreditorIban(), i.getCreditorBic(),
                    i.getAmount(), run.getCurrency(), i.getRemittance()));
        }
        byte[] csv = Csv.render(List.of("payment_run", "execution_date", "end_to_end_id", "creditor_name", "creditor_iban", "creditor_bic", "amount", "currency", "remittance"), rows);
        exported(run, "CSV");
        return new BankFile(run.getNumber() + ".csv", "text/csv; charset=utf-8", csv);
    }

    private PaymentRun exportable(UUID id) {
        PaymentRun run = load(id);
        if (run.getStatus() == PaymentRun.Status.CANCELLED) throw BusinessException.conflict("RUN_CANCELLED", "Payment run " + run.getNumber() + " was cancelled");
        return run;
    }

    private void exported(PaymentRun run, String format) {
        run.exported();
        audit.record(run.getTenantId(), TenantContext.currentUserId(), "PAYMENT_RUN_EXPORTED", "PaymentRun", run.getId(), null, Map.of("format", format));
    }

    private Map<UUID, String> inRuns(UUID tid, Collection<UUID> invoiceIds) {
        Map<UUID, String> out = new HashMap<>();
        if (!invoiceIds.isEmpty()) for (Object[] row : runs.activeRunsOf(tid, invoiceIds)) out.put((UUID) row[0], (String) row[1]);
        return out;
    }

    private PaymentRun load(UUID id) {
        return runs.findByIdAndTenantId(id, TenantContext.requireTenantId()).orElseThrow(() -> BusinessException.notFound("Payment run"));
    }

    private RunView view(PaymentRun r) {
        UUID tid = r.getTenantId();
        Set<UUID> people = new HashSet<>();
        people.add(r.getCreatedBy());
        if (r.getConfirmedBy() != null) people.add(r.getConfirmedBy());
        Map<UUID, String> names = users.names(tid, people);
        List<ItemView> items = r.getItems().stream().map(i -> new ItemView(i.getId(), i.getInvoiceId(), i.getEndToEndId(), i.getSupplierId(), i.getCreditorName(),
                i.getCreditorIban(), i.getCreditorBic(), i.getAmount(), i.getEndToEndId(), i.getRemittance())).toList();
        return new RunView(r.getId(), r.getNumber(), r.getStatus(), r.getExecutionDate(), r.getCurrency(), r.getTotal(), r.getItemCount(), r.getDebtorName(),
                r.getDebtorIban(), r.getDebtorBic(), r.getCreatedBy(), names.get(r.getCreatedBy()), r.getConfirmedBy(),
                r.getConfirmedBy() == null ? null : names.get(r.getConfirmedBy()), r.getConfirmedAt(), r.getExportedAt(), "EUR".equals(r.getCurrency()), items, r.getCreatedAt());
    }
}
