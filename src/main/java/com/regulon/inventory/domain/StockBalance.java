package com.regulon.inventory.domain;

public record StockBalance(long materialId, long warehouseId, long physicalQuantity, long reservedQuantity) {
    public long availableQuantity() { return physicalQuantity - reservedQuantity; }
}
