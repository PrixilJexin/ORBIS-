package com.orbis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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

class InventoryTest extends ProcurementTestBase {

    private static BigDecimal n(JsonNode v) { return new BigDecimal(v.asText()); }

    @Test
    void catalogueAndWarehouseManagementWithPermissions() {
        Team t = team();
        String p = createProduct(t.pm(), "hf-100", "10", "4.50");
        var dup = call(HttpMethod.POST, "/api/v1/products", t.pm().token(), Map.of("sku", "HF-100", "name", "Dup", "unit", "pcs"));
        assertThat(dup.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(HttpMethod.GET, "/api/v1/products/" + p, t.emp().token(), null).getBody().get("sku").asText()).isEqualTo("HF-100");
        assertThat(call(HttpMethod.POST, "/api/v1/products", t.emp().token(), Map.of("sku", "X-1", "name", "n", "unit", "pcs")).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(HttpMethod.POST, "/api/v1/products", t.wm().token(), Map.of("sku", "X-1", "name", "n", "unit", "pcs")).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(HttpMethod.POST, "/api/v1/products", t.pm().token(), Map.of("sku", "bad sku!", "name", "n", "unit", "pcs")).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        var withBarcode = Map.of("sku", "BC-1", "name", "Barcode item", "unit", "pcs", "barcode", "4006381333931");
        assertThat(call(HttpMethod.POST, "/api/v1/products", t.pm().token(), withBarcode).getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(call(HttpMethod.POST, "/api/v1/products", t.pm().token(), Map.of("sku", "BC-2", "name", "x", "unit", "pcs", "barcode", "4006381333931")).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        var renamed = Map.of("sku", "HF-100", "name", "Hydraulic fitting 3/8", "unit", "pcs", "reorderThreshold", "20");
        assertThat(call(HttpMethod.PUT, "/api/v1/products/" + p, t.pm().token(), renamed).getBody().get("name").asText()).isEqualTo("Hydraulic fitting 3/8");
        assertThat(call(HttpMethod.PUT, "/api/v1/products/" + p, t.pm().token(), Map.of("sku", "NEW-SKU", "name", "x", "unit", "pcs")).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        assertThat(call(HttpMethod.GET, "/api/v1/products?q=fitting", t.emp().token(), null).getBody().get("totalElements").asInt()).isEqualTo(1);
        assertThat(call(HttpMethod.GET, "/api/v1/products?sort=hack", t.emp().token(), null).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        // a preferred supplier must belong to the tenant
        Team other = team();
        String foreign = createSupplier(other.pm());
        assertThat(call(HttpMethod.POST, "/api/v1/products", t.pm().token(), Map.of("sku", "PS-1", "name", "n", "unit", "pcs", "preferredSupplierId", foreign)).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);

        // warehouses: only the warehouse manager/owner write, manager must be a tenant user
        assertThat(call(HttpMethod.POST, "/api/v1/warehouses", t.pm().token(), Map.of("code", "W1", "name", "n")).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        var created = call(HttpMethod.POST, "/api/v1/warehouses", t.wm().token(), Map.of("code", "w1", "name", "Main", "managerId", t.wm().userId().toString()));
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(created.getBody().get("code").asText()).isEqualTo("W1");
        assertThat(created.getBody().get("managerName").asText()).contains("WAREHOUSE_MANAGER");
        assertThat(call(HttpMethod.POST, "/api/v1/warehouses", t.wm().token(), Map.of("code", "W1", "name", "dup")).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(HttpMethod.POST, "/api/v1/warehouses", t.wm().token(), Map.of("code", "W2", "name", "n", "managerId", other.owner().userId().toString())).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.GET, "/api/v1/warehouses", t.dm().token(), null).getBody().size()).isEqualTo(1);
        assertThat(call(HttpMethod.GET, "/api/v1/warehouses", t.emp().token(), null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void everyStockOperationIsLedgeredAndRulesHold() {
        Team t = team();
        String p = createProduct(t.pm(), "BOLT-1", "0", "1");
        String w1 = createWarehouse(t.wm(), "W1");
        String w2 = createWarehouse(t.wm(), "W2");

        assertThat(adjust(t.wm(), w1, p, "10").getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(n(stockOf(t.wm(), w1, p).get("quantity"))).isEqualByComparingTo("10");

        assertThat(call(HttpMethod.POST, "/api/v1/inventory/reserve", t.wm().token(), Map.of("warehouseId", w1, "productId", p, "quantity", "4")).getStatusCode()).isEqualTo(HttpStatus.CREATED);
        JsonNode s = stockOf(t.wm(), w1, p);
        assertThat(n(s.get("reserved"))).isEqualByComparingTo("4");
        assertThat(n(s.get("available"))).isEqualByComparingTo("6");

        var tooMuch = call(HttpMethod.POST, "/api/v1/inventory/reserve", t.wm().token(), Map.of("warehouseId", w1, "productId", p, "quantity", "7"));
        assertThat(tooMuch.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(tooMuch.getBody().get("code").asText()).isEqualTo("INSUFFICIENT_STOCK");

        assertThat(call(HttpMethod.POST, "/api/v1/inventory/consume", t.wm().token(), Map.of("warehouseId", w1, "productId", p, "quantity", "3")).getStatusCode()).isEqualTo(HttpStatus.CREATED);
        // on hand 7, reserved 4 -> only 3 available: consuming 4 unreserved is refused, consuming 4 from the reservation is fine
        assertThat(call(HttpMethod.POST, "/api/v1/inventory/consume", t.wm().token(), Map.of("warehouseId", w1, "productId", p, "quantity", "4")).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(call(HttpMethod.POST, "/api/v1/inventory/consume", t.wm().token(), Map.of("warehouseId", w1, "productId", p, "quantity", "2", "fromReservation", true)).getStatusCode()).isEqualTo(HttpStatus.CREATED);
        s = stockOf(t.wm(), w1, p);
        assertThat(n(s.get("quantity"))).isEqualByComparingTo("5");
        assertThat(n(s.get("reserved"))).isEqualByComparingTo("2");

        assertThat(call(HttpMethod.POST, "/api/v1/inventory/release", t.wm().token(), Map.of("warehouseId", w1, "productId", p, "quantity", "3")).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(call(HttpMethod.POST, "/api/v1/inventory/release", t.wm().token(), Map.of("warehouseId", w1, "productId", p, "quantity", "2")).getStatusCode()).isEqualTo(HttpStatus.CREATED);

        var transfer = call(HttpMethod.POST, "/api/v1/inventory/transfer", t.wm().token(), Map.of("fromWarehouseId", w1, "toWarehouseId", w2, "productId", p, "quantity", "5"));
        assertThat(transfer.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(transfer.getBody().size()).isEqualTo(2);
        assertThat(n(stockOf(t.wm(), w1, p).get("quantity"))).isEqualByComparingTo("0");
        assertThat(n(stockOf(t.wm(), w2, p).get("quantity"))).isEqualByComparingTo("5");
        assertThat(call(HttpMethod.POST, "/api/v1/inventory/transfer", t.wm().token(), Map.of("fromWarehouseId", w1, "toWarehouseId", w2, "productId", p, "quantity", "1")).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(call(HttpMethod.POST, "/api/v1/inventory/transfer", t.wm().token(), Map.of("fromWarehouseId", w1, "toWarehouseId", w1, "productId", p, "quantity", "1")).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        // ledger: successful operations only (refused ones left no trace); after-values chain correctly
        var moves = call(HttpMethod.GET, "/api/v1/inventory/movements?productId=" + p + "&warehouseId=" + w1 + "&sort=createdAt&dir=asc&size=50", t.pm().token(), null).getBody();
        List<String> types = new ArrayList<>();
        moves.get("items").forEach(m -> types.add(m.get("type").asText()));
        assertThat(types).containsExactly("ADJUSTMENT", "RESERVATION", "CONSUMPTION", "CONSUMPTION", "RELEASE", "TRANSFER_OUT");
        BigDecimal running = BigDecimal.ZERO;
        for (JsonNode m : moves.get("items")) {
            running = running.add(n(m.get("quantityDelta")));
            assertThat(n(m.get("quantityAfter"))).isEqualByComparingTo(running);
        }
        assertThat(running).isEqualByComparingTo("0");
        assertThat(moves.at("/items/0/reason").asText()).isEqualTo("Cycle count");
        assertThat(moves.at("/items/0/userName").asText()).contains("WAREHOUSE_MANAGER");
        assertThat(call(HttpMethod.GET, "/api/v1/inventory/movements?type=TRANSFER_IN", t.pm().token(), null).getBody().get("totalElements").asInt()).isEqualTo(1);
    }

    @Test
    void adjustmentsNeedAuthorizationReasonAndPlausibleQuantity() {
        Team t = team();
        String p = createProduct(t.pm(), "AD-1", "0", "1");
        String w = createWarehouse(t.wm(), "W1");
        assertThat(adjust(t.pm(), w, p, "5").getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(adjust(t.emp(), w, p, "5").getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(adjust(t.fm(), w, p, "5").getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(adjust(t.wm(), w, p, "0").getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(call(HttpMethod.POST, "/api/v1/inventory/adjust", t.wm().token(), Map.of("warehouseId", w, "productId", p, "quantityDelta", "3")).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        var neg = adjust(t.wm(), w, p, "-1");
        assertThat(neg.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(neg.getBody().get("code").asText()).isEqualTo("INSUFFICIENT_STOCK");
        assertThat(stockOf(t.wm(), w, p)).isNull();

        assertThat(adjust(t.owner(), w, p, "2").getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE tenant_id=? AND action='INVENTORY_ADJUSTED'", Long.class, t.owner().tenantId())).isEqualTo(1);
    }

    @Test
    void negativeStockOnlyWhenOrganizationPermitsIt() {
        Team t = team();
        String p = createProduct(t.pm(), "NEG-1", "0", "1");
        String w = createWarehouse(t.wm(), "W1");
        assertThat(adjust(t.wm(), w, p, "-1").getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        var settings = Map.of("legalName", "Neg GmbH", "country", "DE", "currency", "EUR", "timeZone", "Europe/Berlin", "allowNegativeStock", true);
        assertThat(call(HttpMethod.PUT, "/api/v1/organization", t.owner().token(), settings).getBody().get("allowNegativeStock").asBoolean()).isTrue();
        assertThat(adjust(t.wm(), w, p, "-1").getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(n(stockOf(t.wm(), w, p).get("quantity"))).isEqualByComparingTo("-1");
        // even then, reserved stock may not exceed what exists
        assertThat(call(HttpMethod.POST, "/api/v1/inventory/reserve", t.wm().token(), Map.of("warehouseId", w, "productId", p, "quantity", "1")).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    }

    @Test
    void concurrentConsumptionNeverOversellsStock() throws Exception {
        Team t = team();
        String p = createProduct(t.pm(), "RACE-1", "0", "1");
        String w = createWarehouse(t.wm(), "W1");
        adjust(t.wm(), w, p, "10");

        ExecutorService pool = Executors.newFixedThreadPool(8);
        List<Future<HttpStatus>> results = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            Callable<HttpStatus> task = () -> (HttpStatus) call(HttpMethod.POST, "/api/v1/inventory/consume", t.wm().token(),
                    Map.of("warehouseId", w, "productId", p, "quantity", "1")).getStatusCode();
            results.add(pool.submit(task));
        }
        int ok = 0, refused = 0;
        for (Future<HttpStatus> f : results) {
            HttpStatus s = f.get();
            if (s == HttpStatus.CREATED) ok++; else if (s == HttpStatus.UNPROCESSABLE_ENTITY) refused++;
        }
        pool.shutdown();
        assertThat(ok).isEqualTo(10);
        assertThat(refused).isEqualTo(10);
        assertThat(n(stockOf(t.wm(), w, p).get("quantity"))).isEqualByComparingTo("0");
        // every unit that left has a movement: 1 adjustment + 10 consumptions
        assertThat(jdbc.queryForObject("SELECT count(*) FROM stock_movement WHERE tenant_id=? AND product_id=?::uuid", Long.class, t.owner().tenantId(), p)).isEqualTo(11);
    }

    @Test
    void opposingConcurrentTransfersDoNotDeadlockAndConserveStock() throws Exception {
        Team t = team();
        String p = createProduct(t.pm(), "XFER-1", "0", "1");
        String a = createWarehouse(t.wm(), "A");
        String b = createWarehouse(t.wm(), "B");
        adjust(t.wm(), a, p, "50");
        adjust(t.wm(), b, p, "50");

        ExecutorService pool = Executors.newFixedThreadPool(8);
        List<Future<HttpStatus>> results = new ArrayList<>();
        for (int i = 0; i < 16; i++) {
            String from = i % 2 == 0 ? a : b, to = i % 2 == 0 ? b : a;
            Callable<HttpStatus> task = () -> (HttpStatus) call(HttpMethod.POST, "/api/v1/inventory/transfer", t.wm().token(),
                    Map.of("fromWarehouseId", from, "toWarehouseId", to, "productId", p, "quantity", "2")).getStatusCode();
            results.add(pool.submit(task));
        }
        for (Future<HttpStatus> f : results) assertThat(f.get()).isEqualTo(HttpStatus.CREATED);
        pool.shutdown();
        BigDecimal total = n(stockOf(t.wm(), a, p).get("quantity")).add(n(stockOf(t.wm(), b, p).get("quantity")));
        assertThat(total).isEqualByComparingTo("100");
    }

    @Test
    void movementLedgerIsAppendOnlyAtDatabaseLevel() {
        Team t = team();
        String p = createProduct(t.pm(), "LEDGER-1", "0", "1");
        String w = createWarehouse(t.wm(), "W1");
        adjust(t.wm(), w, p, "5");
        assertThatThrownBy(() -> jdbc.update("UPDATE stock_movement SET quantity_delta = 999 WHERE tenant_id = ?", t.owner().tenantId())).hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM stock_movement WHERE tenant_id = ?", t.owner().tenantId())).hasMessageContaining("append-only");
    }

    @Test
    void inactiveWarehouseAndDiscontinuedProductBlockStockChanges() {
        Team t = team();
        String p = createProduct(t.pm(), "STATE-1", "0", "1");
        String w = createWarehouse(t.wm(), "W1");
        adjust(t.wm(), w, p, "5");

        assertThat(call(HttpMethod.PUT, "/api/v1/products/" + p + "/status", t.pm().token(), Map.of("status", "DISCONTINUED")).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(HttpMethod.POST, "/api/v1/inventory/reserve", t.wm().token(), Map.of("warehouseId", w, "productId", p, "quantity", "1")).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(call(HttpMethod.POST, "/api/v1/inventory/consume", t.wm().token(), Map.of("warehouseId", w, "productId", p, "quantity", "1")).getStatusCode()).isEqualTo(HttpStatus.CREATED);

        assertThat(call(HttpMethod.PUT, "/api/v1/warehouses/" + w + "/status", t.wm().token(), Map.of("status", "INACTIVE")).getStatusCode()).isEqualTo(HttpStatus.OK);
        var blocked = call(HttpMethod.POST, "/api/v1/inventory/consume", t.wm().token(), Map.of("warehouseId", w, "productId", p, "quantity", "1"));
        assertThat(blocked.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(blocked.getBody().get("code").asText()).isEqualTo("WAREHOUSE_INACTIVE");
    }

    @Test
    void dashboardAggregatesRealStockData() {
        Team t = team();
        String low = createProduct(t.pm(), "LOW-1", "5", "10.00");
        String out = createProduct(t.pm(), "OUT-1", "5", "3.00");
        String ok = createProduct(t.pm(), "OK-1", "0", "2.50");
        String w1 = createWarehouse(t.wm(), "W1");
        String w2 = createWarehouse(t.wm(), "W2");
        adjust(t.wm(), w1, low, "3");
        adjust(t.wm(), w1, ok, "100");
        adjust(t.wm(), w2, ok, "20");

        JsonNode d = call(HttpMethod.GET, "/api/v1/inventory/dashboard", t.fm().token(), null).getBody();
        assertThat(d.get("totalSkus").asInt()).isEqualTo(3);
        // 3 x 10.00 + 120 x 2.50 = 330.00
        assertThat(n(d.get("totalStockValue"))).isEqualByComparingTo("330.00");
        assertThat(d.get("lowStock").size()).isEqualTo(1);
        assertThat(d.at("/lowStock/0/sku").asText()).isEqualTo("LOW-1");
        assertThat(d.get("outOfStock").size()).isEqualTo(1);
        assertThat(d.at("/outOfStock/0/sku").asText()).isEqualTo("OUT-1");
        assertThat(d.get("stockByWarehouse").size()).isEqualTo(2);
        assertThat(n(d.at("/stockByWarehouse/0/quantity"))).isEqualByComparingTo("103");
        assertThat(n(d.at("/stockByWarehouse/0/value"))).isEqualByComparingTo("280.00");
        assertThat(d.get("recentMovements").size()).isEqualTo(3);
        assertThat(d.at("/trend/0/day").asText()).isEqualTo(LocalDate.now(java.time.ZoneOffset.UTC).toString());
        assertThat(n(d.at("/trend/0/inbound"))).isEqualByComparingTo("123");
        assertThat(n(d.at("/trend/0/outbound"))).isEqualByComparingTo("0");

        // restocking the low item removes it from the alert list
        adjust(t.wm(), w1, low, "10");
        assertThat(call(HttpMethod.GET, "/api/v1/inventory/dashboard", t.fm().token(), null).getBody().get("lowStock").size()).isZero();
        assertThat(call(HttpMethod.GET, "/api/v1/inventory/dashboard", t.emp().token(), null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(out).isNotBlank();
    }

    @Test
    void crossTenantInventoryAccessIsRejected() {
        Team a = team();
        Team b = team();
        String pa = createProduct(a.pm(), "SECRET-1", "0", "1");
        String wa = createWarehouse(a.wm(), "A1");
        adjust(a.wm(), wa, pa, "9");
        String wb = createWarehouse(b.wm(), "B1");
        String pb = createProduct(b.pm(), "OWN-1", "0", "1");

        assertThat(call(HttpMethod.GET, "/api/v1/products/" + pa, b.owner().token(), null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.PUT, "/api/v1/products/" + pa, b.pm().token(), Map.of("sku", "SECRET-1", "name", "x", "unit", "pcs")).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.GET, "/api/v1/warehouses/" + wa, b.owner().token(), null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.PUT, "/api/v1/warehouses/" + wa + "/status", b.wm().token(), Map.of("status", "INACTIVE")).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(adjust(b.wm(), wa, pa, "1").getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(adjust(b.wm(), wb, pa, "1").getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(adjust(b.wm(), wa, pb, "1").getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.POST, "/api/v1/inventory/transfer", b.wm().token(), Map.of("fromWarehouseId", wa, "toWarehouseId", wb, "productId", pa, "quantity", "1")).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.GET, "/api/v1/inventory/stock?warehouseId=" + wa, b.owner().token(), null).getBody().get("totalElements").asInt()).isZero();
        assertThat(call(HttpMethod.GET, "/api/v1/inventory/movements?productId=" + pa, b.owner().token(), null).getBody().get("totalElements").asInt()).isZero();
        assertThat(call(HttpMethod.GET, "/api/v1/warehouses", b.owner().token(), null).getBody().size()).isEqualTo(1);
        assertThat(n(stockOf(a.wm(), wa, pa).get("quantity"))).isEqualByComparingTo("9");

        // the same SKU may exist independently in two tenants
        assertThat(call(HttpMethod.POST, "/api/v1/products", b.pm().token(), Map.of("sku", "SECRET-1", "name", "mine", "unit", "pcs")).getStatusCode()).isEqualTo(HttpStatus.CREATED);
    }
}
