package com.orbis.procurement;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

public enum RequisitionStatus {
    DRAFT, SUBMITTED, UNDER_REVIEW, APPROVED, REJECTED, CANCELLED, CONVERTED_TO_PURCHASE_ORDER;

    private static final Map<RequisitionStatus, Set<RequisitionStatus>> ALLOWED = Map.of(
        DRAFT, EnumSet.of(SUBMITTED, CANCELLED),
        SUBMITTED, EnumSet.of(UNDER_REVIEW, APPROVED, REJECTED, CANCELLED, DRAFT),
        UNDER_REVIEW, EnumSet.of(UNDER_REVIEW, APPROVED, REJECTED, CANCELLED, DRAFT),
        APPROVED, EnumSet.of(CONVERTED_TO_PURCHASE_ORDER, CANCELLED),
        REJECTED, EnumSet.noneOf(RequisitionStatus.class),
        CANCELLED, EnumSet.noneOf(RequisitionStatus.class),
        CONVERTED_TO_PURCHASE_ORDER, EnumSet.noneOf(RequisitionStatus.class));

    public boolean canGoTo(RequisitionStatus target) { return ALLOWED.get(this).contains(target); }
}
