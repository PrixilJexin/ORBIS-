package com.orbis.integration;

import java.util.Set;

/** The business events an endpoint can subscribe to. Each is an audited action of the platform. */
public final class WebhookEvents {
    public static final String TEST = "webhook.test";
    public static final Set<String> SUBSCRIBABLE = Set.of(
        "REQUISITION_SUBMITTED", "REQUISITION_APPROVED", "REQUISITION_REJECTED",
        "PURCHASE_ORDER_CREATED", "PURCHASE_ORDER_SUBMITTED", "PURCHASE_ORDER_APPROVED", "PURCHASE_ORDER_SENT", "PURCHASE_ORDER_CANCELLED", "PURCHASE_ORDER_CLOSED",
        "GOODS_RECEIVED", "INVENTORY_ADJUSTED",
        "INVOICE_CREATED", "INVOICE_SUBMITTED", "INVOICE_MATCH_EXCEPTIONS", "INVOICE_APPROVED", "INVOICE_PAID", "INVOICE_CANCELLED",
        "CREDIT_NOTE_SUBMITTED", "CREDIT_NOTE_APPROVED", "CREDIT_NOTE_REJECTED", "CREDIT_NOTE_SETTLED", "CREDIT_NOTE_CANCELLED",
        "SUPPLIER_CREATED", "SUPPLIER_UPDATED", "SUPPLIER_STATUS_CHANGED");

    private WebhookEvents() {}
}
