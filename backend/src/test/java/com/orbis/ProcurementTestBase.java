package com.orbis;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/** Fixture helpers: a tenant with one user per role, plus request-body builders. */
abstract class ProcurementTestBase extends AbstractIntegrationTest {

    record Team(Login owner, Login emp, Login dm, Login pm, Login fm, Login wm) {}

    protected Team team() {
        Login owner = register("Org " + uniq());
        return new Team(owner, addUser(owner, "EMPLOYEE"), addUser(owner, "DEPARTMENT_MANAGER"), addUser(owner, "PROCUREMENT_MANAGER"),
                addUser(owner, "FINANCE_MANAGER"), addUser(owner, "WAREHOUSE_MANAGER"));
    }

    /** Invites a user with the first role, then assigns the complete role set. */
    protected Login addUserWithRoles(Login owner, String... roles) {
        Login u = addUser(owner, roles[0]);
        var res = call(HttpMethod.PUT, "/api/v1/users/" + u.userId() + "/roles", owner.token(), Map.of("roles", List.of(roles)));
        if (res.getStatusCode() != HttpStatus.OK) throw new IllegalStateException("role update failed: " + res);
        return u;
    }

    protected Map<String, Object> line(String qty, String cost) {
        Map<String, Object> l = new LinkedHashMap<>();
        l.put("description", "Hydraulic fitting");
        l.put("sku", "HF-100");
        l.put("quantity", qty);
        l.put("unit", "pcs");
        l.put("estimatedUnitCost", cost);
        return l;
    }

    protected Map<String, Object> reqBody(String qty, String cost) {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("department", "Operations");
        b.put("priority", "MEDIUM");
        b.put("requiredDate", LocalDate.now().plusDays(14).toString());
        b.put("justification", "Needed for line 3 maintenance");
        b.put("lines", List.of(line(qty, cost)));
        return b;
    }

    protected Map<String, Object> poLine(String qty, String price, String tax) {
        Map<String, Object> l = new LinkedHashMap<>();
        l.put("description", "Steel bracket");
        l.put("sku", "SB-1");
        l.put("quantity", qty);
        l.put("unitPrice", price);
        l.put("taxRate", tax);
        return l;
    }

    protected Map<String, Object> poBody(String supplierId, Map<String, Object>... lines) {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("supplierId", supplierId);
        b.put("deliveryAddress", "Werkstrasse 1, 70173 Stuttgart");
        b.put("lines", List.of(lines));
        return b;
    }

    protected Map<String, Object> supplierBody(String name) {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("legalName", name);
        b.put("country", "DE");
        b.put("email", "sales@" + uniq() + ".example.com");
        b.put("category", "Fasteners");
        b.put("paymentTerms", "Net 30");
        return b;
    }

    protected String createSupplier(Login pm) {
        var res = call(HttpMethod.POST, "/api/v1/suppliers", pm.token(), supplierBody("Supplier " + uniq()));
        if (res.getStatusCode() != HttpStatus.CREATED) throw new IllegalStateException("supplier failed: " + res);
        return res.getBody().get("id").asText();
    }

    /** Creates and submits a requisition, returning its id. */
    protected String submittedRequisition(Login requester, String qty, String cost) {
        var created = call(HttpMethod.POST, "/api/v1/requisitions", requester.token(), reqBody(qty, cost));
        if (created.getStatusCode() != HttpStatus.CREATED) throw new IllegalStateException("requisition failed: " + created);
        String id = created.getBody().get("id").asText();
        var sub = call(HttpMethod.POST, "/api/v1/requisitions/" + id + "/submit", requester.token(), null);
        if (sub.getStatusCode() != HttpStatus.OK) throw new IllegalStateException("submit failed: " + sub);
        return id;
    }

    protected String approvalSteps(Login viewer, String entityType, String entityId) {
        ResponseEntity<JsonNode> res = call(HttpMethod.GET, "/api/v1/approvals/instances?entityType=" + entityType + "&entityId=" + entityId, viewer.token(), null);
        List<String> roles = new ArrayList<>();
        JsonNode last = res.getBody().get(res.getBody().size() - 1);
        last.get("tasks").forEach(t -> roles.add(t.get("role").asText()));
        return String.join(",", roles);
    }

    protected Map<String, Object> poLineSku(String sku, String qty, String price) {
        Map<String, Object> l = poLine(qty, price, "19");
        l.put("sku", sku);
        l.put("description", "Item " + sku);
        return l;
    }

    protected String createProduct(Login who, String sku, String threshold, String unitCost) {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("sku", sku);
        b.put("name", "Product " + sku);
        b.put("unit", "pcs");
        b.put("category", "Hydraulics");
        b.put("reorderThreshold", threshold);
        b.put("unitCost", unitCost);
        var res = call(HttpMethod.POST, "/api/v1/products", who.token(), b);
        if (res.getStatusCode() != HttpStatus.CREATED) throw new IllegalStateException("product failed: " + res);
        return res.getBody().get("id").asText();
    }

    protected String createWarehouse(Login who, String code) {
        var res = call(HttpMethod.POST, "/api/v1/warehouses", who.token(), Map.of("code", code, "name", "Warehouse " + code, "address", "Hafenstrasse 5, Hamburg"));
        if (res.getStatusCode() != HttpStatus.CREATED) throw new IllegalStateException("warehouse failed: " + res);
        return res.getBody().get("id").asText();
    }

    protected ResponseEntity<JsonNode> adjust(Login who, String warehouse, String product, String delta) {
        return call(HttpMethod.POST, "/api/v1/inventory/adjust", who.token(), Map.of("warehouseId", warehouse, "productId", product, "quantityDelta", delta, "reason", "Cycle count"));
    }

    protected JsonNode stockOf(Login who, String warehouse, String product) {
        JsonNode page = call(HttpMethod.GET, "/api/v1/inventory/stock?warehouseId=" + warehouse + "&productId=" + product, who.token(), null).getBody();
        return page.get("items").size() == 0 ? null : page.get("items").get(0);
    }

    protected record Order(String id, List<String> lineIds) {}

    /** Creates, approves (amount must stay below 1,000 so only the department manager signs) and sends an order. */
    @SafeVarargs
    protected final Order sentOrder(Team t, String supplier, Map<String, Object>... lines) {
        var created = call(HttpMethod.POST, "/api/v1/purchase-orders", t.pm().token(), poBody(supplier, lines));
        if (created.getStatusCode() != HttpStatus.CREATED) throw new IllegalStateException("po failed: " + created);
        String id = created.getBody().get("id").asText();
        List<String> lineIds = new ArrayList<>();
        created.getBody().get("lines").forEach(l -> lineIds.add(l.get("id").asText()));
        call(HttpMethod.POST, "/api/v1/purchase-orders/" + id + "/submit", t.pm().token(), null);
        if (approve(t.dm(), "purchase-orders", id).getStatusCode() != HttpStatus.OK) throw new IllegalStateException("approve failed");
        call(HttpMethod.POST, "/api/v1/purchase-orders/" + id + "/send", t.pm().token(), null);
        return new Order(id, lineIds);
    }

    protected Map<String, Object> receiptBody(String po, String warehouse, String note, Object... lineSpecs) {
        List<Map<String, Object>> lines = new ArrayList<>();
        for (int i = 0; i < lineSpecs.length; i += 4) {
            Map<String, Object> l = new LinkedHashMap<>();
            l.put("poLineId", lineSpecs[i]);
            l.put("receivedQuantity", lineSpecs[i + 1]);
            l.put("damagedQuantity", lineSpecs[i + 2]);
            l.put("rejectedQuantity", lineSpecs[i + 3]);
            lines.add(l);
        }
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("purchaseOrderId", po);
        b.put("warehouseId", warehouse);
        b.put("deliveryNote", note);
        b.put("lines", lines);
        return b;
    }

    /** A sent order with one catalogue line; if receivedQty is given the warehouse manager books that quantity as accepted. */
    protected Order orderWithReceipt(Team t, String supplier, String qty, String price, String receivedQty) {
        String sku = "INV-" + uniq();
        createProduct(t.pm(), sku, "0", "1");
        Order o = sentOrder(t, supplier, poLineSku(sku, qty, price));
        if (receivedQty != null) {
            String wh = createWarehouse(t.wm(), "W" + uniq().substring(0, 4));
            var r = call(HttpMethod.POST, "/api/v1/goods-receipts", t.wm().token(), receiptBody(o.id(), wh, "DN-" + uniq(), o.lineIds().get(0), receivedQty, "0", "0"));
            if (r.getStatusCode() != HttpStatus.CREATED) throw new IllegalStateException("receipt failed: " + r);
        }
        return o;
    }

    protected Map<String, Object> invLine(String poLineId, String qty, String price, String tax) {
        Map<String, Object> l = new LinkedHashMap<>();
        l.put("poLineId", poLineId);
        l.put("quantity", qty);
        l.put("unitPrice", price);
        l.put("taxRate", tax);
        return l;
    }

    @SafeVarargs
    protected final Map<String, Object> invoiceBody(String poId, String supplierInvoiceNumber, Map<String, Object>... lines) {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("purchaseOrderId", poId);
        b.put("supplierInvoiceNumber", supplierInvoiceNumber);
        b.put("invoiceDate", java.time.LocalDate.now(java.time.ZoneOffset.UTC).toString());
        b.put("dueDate", java.time.LocalDate.now(java.time.ZoneOffset.UTC).plusDays(30).toString());
        b.put("lines", List.of(lines));
        return b;
    }

    protected String createInvoiceOk(Login who, Map<String, Object> body) {
        var res = call(HttpMethod.POST, "/api/v1/invoices", who.token(), body);
        if (res.getStatusCode() != HttpStatus.CREATED) throw new IllegalStateException("invoice failed: " + res);
        return res.getBody().get("id").asText();
    }

    protected ResponseEntity<JsonNode> submitInvoice(Login who, String id) {
        return call(HttpMethod.POST, "/api/v1/invoices/" + id + "/submit", who.token(), null);
    }

    protected ResponseEntity<JsonNode> approve(Login who, String entity, String id) {
        return call(HttpMethod.POST, "/api/v1/" + entity + "/" + id + "/approve", who.token(), Map.of("comment", "ok"));
    }
}
