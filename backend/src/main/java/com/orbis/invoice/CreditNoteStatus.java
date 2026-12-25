package com.orbis.invoice;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

public enum CreditNoteStatus {
    DRAFT, PENDING_APPROVAL, APPROVED, SETTLED, CANCELLED;

    private static final Map<CreditNoteStatus, Set<CreditNoteStatus>> ALLOWED = Map.of(
        DRAFT, EnumSet.of(PENDING_APPROVAL, CANCELLED),
        PENDING_APPROVAL, EnumSet.of(APPROVED, DRAFT, CANCELLED),
        APPROVED, EnumSet.of(SETTLED),
        SETTLED, EnumSet.noneOf(CreditNoteStatus.class),
        CANCELLED, EnumSet.noneOf(CreditNoteStatus.class));

    public boolean canGoTo(CreditNoteStatus target) { return ALLOWED.get(this).contains(target); }

    /** Credit notes in these statuses use up part of the invoice's creditable amount. */
    public static final Set<CreditNoteStatus> COUNTING = EnumSet.of(PENDING_APPROVAL, APPROVED, SETTLED);
}
