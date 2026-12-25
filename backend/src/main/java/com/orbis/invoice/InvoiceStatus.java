package com.orbis.invoice;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

public enum InvoiceStatus {
    DRAFT, MATCH_EXCEPTION, PENDING_APPROVAL, APPROVED, PAID, CANCELLED;

    private static final Map<InvoiceStatus, Set<InvoiceStatus>> ALLOWED = Map.of(
        DRAFT, EnumSet.of(MATCH_EXCEPTION, PENDING_APPROVAL, CANCELLED),
        MATCH_EXCEPTION, EnumSet.of(DRAFT, PENDING_APPROVAL, CANCELLED),
        PENDING_APPROVAL, EnumSet.of(APPROVED, DRAFT, CANCELLED),
        APPROVED, EnumSet.of(PAID),
        PAID, EnumSet.noneOf(InvoiceStatus.class),
        CANCELLED, EnumSet.noneOf(InvoiceStatus.class));

    public boolean canGoTo(InvoiceStatus target) { return ALLOWED.get(this).contains(target); }

    /** Statuses in which the content of the invoice can still be changed. */
    public boolean editable() { return this == DRAFT || this == MATCH_EXCEPTION; }
}
