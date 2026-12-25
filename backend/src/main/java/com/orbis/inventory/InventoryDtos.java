package com.orbis.inventory;

import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class InventoryDtos {
    private InventoryDtos() {}

    // ----- products -----
    public record ProductRequest(
        @NotBlank @Pattern(regexp = "[A-Za-z0-9._/-]{1,64}", message = "letters, digits and . _ / - only") String sku,
        @NotBlank @Size(max = 200) String name,
        @Size(max = 4000) String description,
        @Size(max = 64) String category,
        @NotBlank @Size(max = 16) String unit,
        @Size(max = 64) String barcode,
        @DecimalMin("0") @Digits(integer = 15, fraction = 4) BigDecimal reorderThreshold,
        UUID preferredSupplierId,
        @DecimalMin("0") @Digits(integer = 15, fraction = 4) BigDecimal unitCost) {}

    public record ProductStatusRequest(@NotNull ProductStatus status) {}

    public record ProductView(UUID id, String sku, String name, String description, String category, String unit, String barcode,
                              BigDecimal reorderThreshold, UUID preferredSupplierId, BigDecimal unitCost, ProductStatus status, Instant createdAt) {
        static ProductView of(Product p) {
            return new ProductView(p.getId(), p.getSku(), p.getName(), p.getDescription(), p.getCategory(), p.getUnit(), p.getBarcode(),
                    p.getReorderThreshold(), p.getPreferredSupplierId(), p.getUnitCost(), p.getStatus(), p.getCreatedAt());
        }
    }

    /** Internal reference used by the receiving module. */
    public record ProductRef(UUID id, String sku, String name, ProductStatus status) {}

    // ----- warehouses -----
    public record WarehouseRequest(
        @NotBlank @Pattern(regexp = "[A-Za-z0-9-]{1,16}", message = "1-16 letters, digits or hyphens") String code,
        @NotBlank @Size(max = 200) String name,
        @Size(max = 500) String address,
        UUID managerId) {}

    public record WarehouseStatusRequest(@NotNull WarehouseStatus status) {}

    public record WarehouseView(UUID id, String code, String name, String address, UUID managerId, String managerName, WarehouseStatus status) {}

    // ----- stock -----
    public record AdjustRequest(@NotNull UUID warehouseId, @NotNull UUID productId,
                                @NotNull @Digits(integer = 15, fraction = 4) BigDecimal quantityDelta,
                                @NotBlank @Size(max = 500) String reason) {}

    public record TransferRequest(@NotNull UUID fromWarehouseId, @NotNull UUID toWarehouseId, @NotNull UUID productId,
                                  @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 15, fraction = 4) BigDecimal quantity,
                                  @Size(max = 500) String reason) {}

    public record StockOpRequest(@NotNull UUID warehouseId, @NotNull UUID productId,
                                 @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 15, fraction = 4) BigDecimal quantity,
                                 @Size(max = 500) String reason, Boolean fromReservation) {}

    public record StockView(UUID warehouseId, String warehouseCode, UUID productId, String sku, String productName, String unit,
                            BigDecimal quantity, BigDecimal reserved, BigDecimal available, BigDecimal unitCost, BigDecimal value, BigDecimal reorderThreshold) {}

    public record MovementView(UUID id, MovementType type, UUID warehouseId, String warehouseCode, UUID productId, String sku,
                               BigDecimal quantityDelta, BigDecimal reservedDelta, BigDecimal quantityAfter, BigDecimal reservedAfter,
                               BigDecimal unitCost, String referenceType, UUID referenceId, String reason, UUID userId, String userName, Instant createdAt) {}

    // ----- dashboard -----
    public record ProductStock(UUID productId, String sku, String name, BigDecimal onHand, BigDecimal reorderThreshold) {}
    public record WarehouseStock(UUID warehouseId, String code, String name, long skus, BigDecimal quantity, BigDecimal value) {}
    public record TrendPoint(LocalDate day, BigDecimal inbound, BigDecimal outbound) {}
    public record Dashboard(long totalSkus, BigDecimal totalStockValue, List<ProductStock> lowStock, List<ProductStock> outOfStock,
                            List<MovementView> recentMovements, List<WarehouseStock> stockByWarehouse, List<TrendPoint> trend) {}
}
