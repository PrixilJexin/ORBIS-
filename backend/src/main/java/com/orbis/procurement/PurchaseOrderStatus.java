package com.orbis.procurement;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

public enum PurchaseOrderStatus {
    DRAFT, PENDING_APPROVAL, APPROVED, SENT, PARTIALLY_RECEIVED, FULLY_RECEIVED, CLOSED, CANCELLED;

    private static final Map<PurchaseOrderStatus, Set<PurchaseOrderStatus>> ALLOWED = Map.of(
        DRAFT, EnumSet.of(PENDING_APPROVAL, CANCELLED),
        PENDING_APPROVAL, EnumSet.of(APPROVED, DRAFT, CANCELLED),
        APPROVED, EnumSet.of(SENT, CANCELLED),
        SENT, EnumSet.of(PARTIALLY_RECEIVED, FULLY_RECEIVED, CLOSED, CANCELLED),
        PARTIALLY_RECEIVED, EnumSet.of(PARTIALLY_RECEIVED, FULLY_RECEIVED, CLOSED),
        FULLY_RECEIVED, EnumSet.of(CLOSED),
        CLOSED, EnumSet.noneOf(PurchaseOrderStatus.class),
        CANCELLED, EnumSet.noneOf(PurchaseOrderStatus.class));

    /** Statuses in which the order still represents an open commitment. */
    public static final Set<PurchaseOrderStatus> OPEN = EnumSet.of(DRAFT, PENDING_APPROVAL, APPROVED, SENT, PARTIALLY_RECEIVED, FULLY_RECEIVED);
    /** Statuses in which the order counts as committed spend. */
    public static final Set<PurchaseOrderStatus> COMMITTED = EnumSet.of(APPROVED, SENT, PARTIALLY_RECEIVED, FULLY_RECEIVED, CLOSED);

    public boolean canGoTo(PurchaseOrderStatus target) { return ALLOWED.get(this).contains(target); }
}
