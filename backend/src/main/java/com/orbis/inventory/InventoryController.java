package com.orbis.inventory;

import com.orbis.common.CsvImporter;
import com.orbis.common.PageRequests;
import com.orbis.common.PageResponse;
import com.orbis.inventory.InventoryDtos.*;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
public class InventoryController {
    private static final Set<String> PRODUCT_SORT = Set.of("sku", "name", "category", "status", "createdAt");
    private static final Set<String> STOCK_SORT = Set.of("quantity", "reserved", "updatedAt");
    private static final Set<String> MOVEMENT_SORT = Set.of("createdAt", "type");

    private final ProductService products;
    private final WarehouseService warehouses;
    private final StockService stock;
    private final InventoryDashboardService dashboard;
    private final CsvImporter importer;

    public InventoryController(ProductService products, WarehouseService warehouses, StockService stock, InventoryDashboardService dashboard, CsvImporter importer) {
        this.importer = importer;
        this.products = products;
        this.warehouses = warehouses;
        this.stock = stock;
        this.dashboard = dashboard;
    }

    // ----- products -----
    /** Validates the whole file (dryRun=true, the default) or imports it all-or-nothing. */
    @PostMapping(value = "/products/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    CsvImporter.Report importProducts(@RequestParam("file") MultipartFile file, @RequestParam(defaultValue = "true") boolean dryRun) {
        products.assertCanWrite();
        return importer.run(file, ProductRequest.class, dryRun, ProductRequest::sku, products::create);
    }

    @GetMapping("/products/import-template.csv")
    ResponseEntity<String> productTemplate() {
        return ResponseEntity.ok().contentType(new MediaType("text", "csv", java.nio.charset.StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"products-template.csv\"").body(CsvImporter.template(ProductRequest.class));
    }

    @PostMapping("/products") @ResponseStatus(HttpStatus.CREATED)
    ProductView createProduct(@Valid @RequestBody ProductRequest r) { return products.create(r); }

    @GetMapping("/products")
    PageResponse<ProductView> products(@RequestParam(required = false) String q, @RequestParam(required = false) String category,
                                       @RequestParam(required = false) ProductStatus status, @RequestParam(defaultValue = "0") int page,
                                       @RequestParam(defaultValue = "20") int size, @RequestParam(required = false) String sort,
                                       @RequestParam(required = false) String dir) {
        return PageResponse.of(products.search(q, category, status, PageRequests.of(page, size, sort, dir == null ? "asc" : dir, PRODUCT_SORT, "sku")));
    }

    @GetMapping("/products/{id}") ProductView product(@PathVariable UUID id) { return products.get(id); }

    @PutMapping("/products/{id}") ProductView updateProduct(@PathVariable UUID id, @Valid @RequestBody ProductRequest r) { return products.update(id, r); }

    @PutMapping("/products/{id}/status") ProductView productStatus(@PathVariable UUID id, @Valid @RequestBody ProductStatusRequest r) { return products.changeStatus(id, r.status()); }

    // ----- warehouses -----
    @PostMapping("/warehouses") @ResponseStatus(HttpStatus.CREATED)
    WarehouseView createWarehouse(@Valid @RequestBody WarehouseRequest r) { return warehouses.create(r); }

    @GetMapping("/warehouses") List<WarehouseView> warehouses() { return warehouses.list(); }

    @GetMapping("/warehouses/{id}") WarehouseView warehouse(@PathVariable UUID id) { return warehouses.get(id); }

    @PutMapping("/warehouses/{id}") WarehouseView updateWarehouse(@PathVariable UUID id, @Valid @RequestBody WarehouseRequest r) { return warehouses.update(id, r); }

    @PutMapping("/warehouses/{id}/status") WarehouseView warehouseStatus(@PathVariable UUID id, @Valid @RequestBody WarehouseStatusRequest r) { return warehouses.changeStatus(id, r.status()); }

    // ----- stock -----
    @GetMapping("/inventory/stock")
    PageResponse<StockView> stock(@RequestParam(required = false) UUID warehouseId, @RequestParam(required = false) UUID productId,
                                  @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size,
                                  @RequestParam(required = false) String sort, @RequestParam(required = false) String dir) {
        return PageResponse.of(stock.stock(warehouseId, productId, PageRequests.of(page, size, sort, dir, STOCK_SORT, "updatedAt")));
    }

    @GetMapping("/inventory/movements")
    PageResponse<MovementView> movements(@RequestParam(required = false) UUID warehouseId, @RequestParam(required = false) UUID productId,
                                         @RequestParam(required = false) MovementType type, @RequestParam(defaultValue = "0") int page,
                                         @RequestParam(defaultValue = "20") int size, @RequestParam(required = false) String sort,
                                         @RequestParam(required = false) String dir) {
        return PageResponse.of(stock.movements(warehouseId, productId, type, PageRequests.of(page, size, sort, dir, MOVEMENT_SORT, "createdAt")));
    }

    @PostMapping("/inventory/adjust") @ResponseStatus(HttpStatus.CREATED)
    MovementView adjust(@Valid @RequestBody AdjustRequest r) { return stock.adjust(r); }

    @PostMapping("/inventory/transfer") @ResponseStatus(HttpStatus.CREATED)
    List<MovementView> transfer(@Valid @RequestBody TransferRequest r) { return stock.transfer(r); }

    @PostMapping("/inventory/reserve") @ResponseStatus(HttpStatus.CREATED)
    MovementView reserve(@Valid @RequestBody StockOpRequest r) { return stock.reserve(r); }

    @PostMapping("/inventory/release") @ResponseStatus(HttpStatus.CREATED)
    MovementView release(@Valid @RequestBody StockOpRequest r) { return stock.release(r); }

    @PostMapping("/inventory/consume") @ResponseStatus(HttpStatus.CREATED)
    MovementView consume(@Valid @RequestBody StockOpRequest r) { return stock.consume(r); }

    @GetMapping("/inventory/dashboard")
    Dashboard dashboard(@RequestParam(defaultValue = "30") int days) { return dashboard.dashboard(days); }
}
