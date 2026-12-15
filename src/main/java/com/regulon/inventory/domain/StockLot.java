package com.regulon.inventory.domain;

/** {@code shade} is the lot's immutable shade from receipt, or "" when none was entered. */
public record StockLot(long id, long materialId, long warehouseId, String lotCode, String rollCode,
                       long physicalQuantity, long reservedQuantity, String shade) {
    public long availableQuantity() { return physicalQuantity - reservedQuantity; }
}
