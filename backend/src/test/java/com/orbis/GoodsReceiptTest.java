package com.orbis;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;

class GoodsReceiptTest extends ProcurementTestBase {

    private static BigDecimal n(JsonNode v) { return new BigDecimal(v.asText()); }

    private String status(Team t, String po) {
        return call(HttpMethod.GET, "/api/v1/purchase-orders/" + po, t.pm().token(), null).getBody().get("status").asText();
    }

    @Test
    void partialThenCompleteDeliveryUpdatesInventoryAndOrderStatus() {
        Team t = team();
        String supplier = createSupplier(t.pm());
        String s1 = createProduct(t.pm(), "S1", "0", "1"), s2 = createProduct(t.pm(), "S2", "0", "1");
        String wh = createWarehouse(t.wm(), "MAIN");
        Order o = sentOrder(t, supplier, poLineSku("S1", "10", "5"), poLineSku("S2", "4", "20"));

        var exp = call(HttpMethod.GET, "/api/v1/goods-receipts/expected/" + o.id(), t.wm().token(), null).getBody();
        assertThat(exp.get("receivable").asBoolean()).isTrue();
        assertThat(n(exp.at("/lines/0/remaining"))).isEqualByComparingTo("10");

        // delivery 1: S1 6 delivered (1 damaged, 1 rejected -> 4 accepted); S2 all 4
        var r1 = call(HttpMethod.POST, "/api/v1/goods-receipts", t.wm().token(),
                receiptBody(o.id(), wh, "DN-1001", o.lineIds().get(0), "6", "1", "1", o.lineIds().get(1), "4", "0", "0"));
        assertThat(r1.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(r1.getBody().get("number").asText()).matches("GR-\\d{4}-000001");
        assertThat(r1.getBody().get("purchaseOrderStatus").asText()).isEqualTo("PARTIALLY_RECEIVED");
        assertThat(n(r1.getBody().at("/lines/0/acceptedQuantity"))).isEqualByComparingTo("4");
        assertThat(n(r1.getBody().at("/lines/0/damagedQuantity"))).isEqualByComparingTo("1");
        assertThat(status(t, o.id())).isEqualTo("PARTIALLY_RECEIVED");
        assertThat(n(stockOf(t.wm(), wh, s1).get("quantity"))).isEqualByComparingTo("4");
        assertThat(n(stockOf(t.wm(), wh, s2).get("quantity"))).isEqualByComparingTo("4");

        var exp2 = call(HttpMethod.GET, "/api/v1/goods-receipts/expected/" + o.id(), t.wm().token(), null).getBody();
        assertThat(n(exp2.at("/lines/0/received"))).isEqualByComparingTo("4");
        assertThat(n(exp2.at("/lines/0/remaining"))).isEqualByComparingTo("6");
        assertThat(n(exp2.at("/lines/1/remaining"))).isEqualByComparingTo("0");

        // movements reference the receipt, carry the order price and re-price the product
        var moves = call(HttpMethod.GET, "/api/v1/inventory/movements?productId=" + s1, t.pm().token(), null).getBody();
        assertThat(moves.at("/items/0/type").asText()).isEqualTo("GOODS_RECEIPT");
        assertThat(moves.at("/items/0/referenceId").asText()).isEqualTo(r1.getBody().get("id").asText());
        assertThat(n(moves.at("/items/0/unitCost"))).isEqualByComparingTo("5");
        assertThat(n(call(HttpMethod.GET, "/api/v1/products/" + s2, t.pm().token(), null).getBody().get("unitCost"))).isEqualByComparingTo("20");

        // delivery 2 completes the order
        var r2 = call(HttpMethod.POST, "/api/v1/goods-receipts", t.wm().token(), receiptBody(o.id(), wh, "DN-1002", o.lineIds().get(0), "6", "0", "0"));
        assertThat(r2.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(r2.getBody().get("number").asText()).endsWith("000002");
        assertThat(r2.getBody().get("purchaseOrderStatus").asText()).isEqualTo("FULLY_RECEIVED");
        assertThat(status(t, o.id())).isEqualTo("FULLY_RECEIVED");
        assertThat(n(stockOf(t.wm(), wh, s1).get("quantity"))).isEqualByComparingTo("10");

        // history, audit, and the finished order can be closed but not received again
        assertThat(call(HttpMethod.GET, "/api/v1/goods-receipts?purchaseOrderId=" + o.id(), t.pm().token(), null).getBody().get("totalElements").asInt()).isEqualTo(2);
        assertThat(call(HttpMethod.GET, "/api/v1/goods-receipts/" + r1.getBody().get("id").asText(), t.fm().token(), null).getBody().get("receivedByName").asText()).contains("WAREHOUSE_MANAGER");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE tenant_id=? AND action='GOODS_RECEIVED'", Long.class, t.owner().tenantId())).isEqualTo(2);
        var poHistory = call(HttpMethod.GET, "/api/v1/purchase-orders/" + o.id() + "/history", t.pm().token(), null).getBody();
        assertThat(poHistory.get(poHistory.size() - 1).get("to").asText()).isEqualTo("FULLY_RECEIVED");
        assertThat(call(HttpMethod.POST, "/api/v1/goods-receipts", t.wm().token(), receiptBody(o.id(), wh, "DN-1003", o.lineIds().get(0), "1", "0", "0")).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(HttpMethod.POST, "/api/v1/purchase-orders/" + o.id() + "/close", t.pm().token(), null).getBody().get("status").asText()).isEqualTo("CLOSED");

        // purchase-history spend counts the committed order
        assertThat(n(call(HttpMethod.GET, "/api/v1/suppliers/" + supplier + "/purchase-history", t.pm().token(), null).getBody().get("committedSpend"))).isGreaterThan(BigDecimal.ZERO);
    }

    @Test
    void duplicateDeliveryNoteIsRejectedAndStockUnchanged() {
        Team t = team();
        String supplier = createSupplier(t.pm());
        String p = createProduct(t.pm(), "D1", "0", "1");
        String wh = createWarehouse(t.wm(), "MAIN");
        Order o = sentOrder(t, supplier, poLineSku("D1", "10", "5"));

        assertThat(call(HttpMethod.POST, "/api/v1/goods-receipts", t.wm().token(), receiptBody(o.id(), wh, "DN-7", o.lineIds().get(0), "3", "0", "0")).getStatusCode()).isEqualTo(HttpStatus.CREATED);
        var dup = call(HttpMethod.POST, "/api/v1/goods-receipts", t.wm().token(), receiptBody(o.id(), wh, "  dn-7 ", o.lineIds().get(0), "3", "0", "0"));
        assertThat(dup.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(dup.getBody().get("code").asText()).isEqualTo("DUPLICATE_RECEIPT");
        assertThat(n(stockOf(t.wm(), wh, p).get("quantity"))).isEqualByComparingTo("3");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM goods_receipt WHERE tenant_id=?", Long.class, t.owner().tenantId())).isEqualTo(1);
    }

    @Test
    void quantityRulesAreEnforced() {
        Team t = team();
        String supplier = createSupplier(t.pm());
        String p = createProduct(t.pm(), "Q1", "0", "1");
        String wh = createWarehouse(t.wm(), "MAIN");
        Order o = sentOrder(t, supplier, poLineSku("Q1", "10", "5"));
        String line = o.lineIds().get(0);

        var over = call(HttpMethod.POST, "/api/v1/goods-receipts", t.wm().token(), receiptBody(o.id(), wh, "DN-A", line, "11", "0", "0"));
        assertThat(over.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(over.getBody().get("code").asText()).isEqualTo("OVER_RECEIPT");
        assertThat(call(HttpMethod.POST, "/api/v1/goods-receipts", t.wm().token(), receiptBody(o.id(), wh, "DN-B", line, "5", "3", "3")).getBody().get("code").asText()).isEqualTo("DAMAGED_EXCEEDS_RECEIVED");
        assertThat(call(HttpMethod.POST, "/api/v1/goods-receipts", t.wm().token(), receiptBody(o.id(), wh, "DN-C", line, "0", "0", "0")).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(HttpMethod.POST, "/api/v1/goods-receipts", t.wm().token(), receiptBody(o.id(), wh, "DN-D", line, "-1", "0", "0")).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(HttpMethod.POST, "/api/v1/goods-receipts", t.wm().token(), receiptBody(o.id(), wh, "DN-E", java.util.UUID.randomUUID().toString(), "1", "0", "0")).getBody().get("code").asText()).isEqualTo("LINE_NOT_ON_ORDER");
        assertThat(call(HttpMethod.POST, "/api/v1/goods-receipts", t.wm().token(), receiptBody(o.id(), wh, "DN-F", line, "1", "0", "0", line, "1", "0", "0")).getBody().get("code").asText()).isEqualTo("DUPLICATE_LINE");
        // fully damaged delivery: recorded, nothing enters stock, order stays open
        var allBad = call(HttpMethod.POST, "/api/v1/goods-receipts", t.wm().token(), receiptBody(o.id(), wh, "DN-G", line, "2", "2", "0"));
        assertThat(allBad.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(stockOf(t.wm(), wh, p)).isNull();
        assertThat(status(t, o.id())).isEqualTo("PARTIALLY_RECEIVED");
    }

    @Test
    void failedReceiptLeavesNoPartialStateBehind() {
        Team t = team();
        String supplier = createSupplier(t.pm());
        String p1 = createProduct(t.pm(), "A1", "0", "1");
        createProduct(t.pm(), "A2", "0", "1");
        String wh = createWarehouse(t.wm(), "MAIN");
        Order o = sentOrder(t, supplier, poLineSku("A1", "5", "5"), poLineSku("A2", "5", "5"));

        // line 1 is valid, line 2 over-receives: the whole receipt must fail
        var res = call(HttpMethod.POST, "/api/v1/goods-receipts", t.wm().token(),
                receiptBody(o.id(), wh, "DN-ATOMIC", o.lineIds().get(0), "5", "0", "0", o.lineIds().get(1), "6", "0", "0"));
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(stockOf(t.wm(), wh, p1)).isNull();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM stock_movement WHERE tenant_id=?", Long.class, t.owner().tenantId())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM goods_receipt WHERE tenant_id=?", Long.class, t.owner().tenantId())).isZero();
        assertThat(status(t, o.id())).isEqualTo("SENT");

        // a failure after lines were validated (inactive warehouse) also changes nothing
        call(HttpMethod.PUT, "/api/v1/warehouses/" + wh + "/status", t.wm().token(), Map.of("status", "INACTIVE"));
        assertThat(call(HttpMethod.POST, "/api/v1/goods-receipts", t.wm().token(), receiptBody(o.id(), wh, "DN-X", o.lineIds().get(0), "1", "0", "0")).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(status(t, o.id())).isEqualTo("SENT");

        // after the failures a correct receipt still works with the same delivery note (nothing was persisted)
        call(HttpMethod.PUT, "/api/v1/warehouses/" + wh + "/status", t.wm().token(), Map.of("status", "ACTIVE"));
        assertThat(call(HttpMethod.POST, "/api/v1/goods-receipts", t.wm().token(), receiptBody(o.id(), wh, "DN-ATOMIC", o.lineIds().get(0), "5", "0", "0", o.lineIds().get(1), "5", "0", "0")).getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(status(t, o.id())).isEqualTo("FULLY_RECEIVED");
    }

    @Test
    void onlyDispatchedOrdersCanBeReceived() {
        Team t = team();
        String supplier = createSupplier(t.pm());
        createProduct(t.pm(), "R1", "0", "1");
        String wh = createWarehouse(t.wm(), "MAIN");

        var draft = call(HttpMethod.POST, "/api/v1/purchase-orders", t.pm().token(), poBody(supplier, poLineSku("R1", "5", "5"))).getBody();
        String draftLine = draft.at("/lines/0/id").asText();
        var res = call(HttpMethod.POST, "/api/v1/goods-receipts", t.wm().token(), receiptBody(draft.get("id").asText(), wh, "DN-1", draftLine, "1", "0", "0"));
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(res.getBody().get("code").asText()).isEqualTo("NOT_RECEIVABLE");
        assertThat(call(HttpMethod.GET, "/api/v1/goods-receipts/expected/" + draft.get("id").asText(), t.wm().token(), null).getBody().get("receivable").asBoolean()).isFalse();

        Order cancelled = sentOrder(t, supplier, poLineSku("R1", "5", "5"));
        call(HttpMethod.POST, "/api/v1/purchase-orders/" + cancelled.id() + "/cancel", t.pm().token(), null);
        assertThat(call(HttpMethod.POST, "/api/v1/goods-receipts", t.wm().token(), receiptBody(cancelled.id(), wh, "DN-2", cancelled.lineIds().get(0), "1", "0", "0")).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void lineWithoutCatalogueProductCannotBeStocked() {
        Team t = team();
        String supplier = createSupplier(t.pm());
        String wh = createWarehouse(t.wm(), "MAIN");
        Order o = sentOrder(t, supplier, poLineSku("NO-SUCH-SKU", "5", "5"));
        var res = call(HttpMethod.POST, "/api/v1/goods-receipts", t.wm().token(), receiptBody(o.id(), wh, "DN-1", o.lineIds().get(0), "1", "0", "0"));
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(res.getBody().get("code").asText()).isEqualTo("PRODUCT_NOT_FOUND");
    }

    @Test
    void receivingPermissions() {
        Team t = team();
        String supplier = createSupplier(t.pm());
        createProduct(t.pm(), "P1", "0", "1");
        String wh = createWarehouse(t.wm(), "MAIN");
        Order o = sentOrder(t, supplier, poLineSku("P1", "5", "5"));
        var body = receiptBody(o.id(), wh, "DN-1", o.lineIds().get(0), "1", "0", "0");

        assertThat(call(HttpMethod.POST, "/api/v1/goods-receipts", t.pm().token(), body).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(HttpMethod.POST, "/api/v1/goods-receipts", t.emp().token(), body).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(HttpMethod.POST, "/api/v1/goods-receipts", t.fm().token(), body).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(HttpMethod.POST, "/api/v1/goods-receipts", null, body).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        var ok = call(HttpMethod.POST, "/api/v1/goods-receipts", t.wm().token(), body);
        assertThat(ok.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        String id = ok.getBody().get("id").asText();
        assertThat(call(HttpMethod.GET, "/api/v1/goods-receipts/" + id, t.pm().token(), null).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(HttpMethod.GET, "/api/v1/goods-receipts/" + id, t.emp().token(), null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void concurrentIdenticalDeliveriesAreReceivedExactlyOnce() throws Exception {
        Team t = team();
        String supplier = createSupplier(t.pm());
        String p = createProduct(t.pm(), "C1", "0", "1");
        String wh = createWarehouse(t.wm(), "MAIN");
        Order o = sentOrder(t, supplier, poLineSku("C1", "10", "5"));

        ExecutorService pool = Executors.newFixedThreadPool(6);
        List<Future<HttpStatus>> results = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            Callable<HttpStatus> task = () -> (HttpStatus) call(HttpMethod.POST, "/api/v1/goods-receipts", t.wm().token(),
                    receiptBody(o.id(), wh, "DN-SAME", o.lineIds().get(0), "3", "0", "0")).getStatusCode();
            results.add(pool.submit(task));
        }
        int created = 0, conflicts = 0;
        for (Future<HttpStatus> f : results) {
            HttpStatus s = f.get();
            if (s == HttpStatus.CREATED) created++; else if (s == HttpStatus.CONFLICT) conflicts++;
        }
        pool.shutdown();
        assertThat(created).isEqualTo(1);
        assertThat(conflicts).isEqualTo(5);
        assertThat(n(stockOf(t.wm(), wh, p).get("quantity"))).isEqualByComparingTo("3");
    }

    @Test
    void concurrentDistinctDeliveriesCannotExceedTheOrderedQuantity() throws Exception {
        Team t = team();
        String supplier = createSupplier(t.pm());
        String p = createProduct(t.pm(), "C2", "0", "1");
        String wh = createWarehouse(t.wm(), "MAIN");
        Order o = sentOrder(t, supplier, poLineSku("C2", "10", "5"));

        ExecutorService pool = Executors.newFixedThreadPool(5);
        List<Future<HttpStatus>> results = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            String note = "DN-" + i;
            Callable<HttpStatus> task = () -> (HttpStatus) call(HttpMethod.POST, "/api/v1/goods-receipts", t.wm().token(),
                    receiptBody(o.id(), wh, note, o.lineIds().get(0), "4", "0", "0")).getStatusCode();
            results.add(pool.submit(task));
        }
        int ok = 0, refused = 0;
        for (Future<HttpStatus> f : results) {
            HttpStatus s = f.get();
            if (s == HttpStatus.CREATED) ok++; else if (s == HttpStatus.UNPROCESSABLE_ENTITY) refused++;
        }
        pool.shutdown();
        assertThat(ok).isEqualTo(2);
        assertThat(refused).isEqualTo(3);
        assertThat(n(stockOf(t.wm(), wh, p).get("quantity"))).isEqualByComparingTo("8");
    }

    @Test
    void crossTenantReceivingIsRejected() {
        Team a = team();
        Team b = team();
        String supplier = createSupplier(a.pm());
        createProduct(a.pm(), "X1", "0", "1");
        String whA = createWarehouse(a.wm(), "A-MAIN");
        Order oa = sentOrder(a, supplier, poLineSku("X1", "5", "5"));
        var ra = call(HttpMethod.POST, "/api/v1/goods-receipts", a.wm().token(), receiptBody(oa.id(), whA, "DN-A", oa.lineIds().get(0), "2", "0", "0"));
        String receiptA = ra.getBody().get("id").asText();

        String whB = createWarehouse(b.wm(), "B-MAIN");
        assertThat(call(HttpMethod.POST, "/api/v1/goods-receipts", b.wm().token(), receiptBody(oa.id(), whB, "DN-B", oa.lineIds().get(0), "1", "0", "0")).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.POST, "/api/v1/goods-receipts", b.wm().token(), receiptBody(oa.id(), whA, "DN-B", oa.lineIds().get(0), "1", "0", "0")).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.GET, "/api/v1/goods-receipts/" + receiptA, b.owner().token(), null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.GET, "/api/v1/goods-receipts/expected/" + oa.id(), b.owner().token(), null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.GET, "/api/v1/goods-receipts?purchaseOrderId=" + oa.id(), b.owner().token(), null).getBody().get("totalElements").asInt()).isZero();

        // A's order is untouched by B's attempts
        assertThat(status(a, oa.id())).isEqualTo("PARTIALLY_RECEIVED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM goods_receipt WHERE tenant_id=?", Long.class, a.owner().tenantId())).isEqualTo(1);
        assertThat(LocalDate.now()).isNotNull();
    }
}
