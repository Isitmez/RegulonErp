package com.regulon.inventory.domain;

public record StockLot(long id, long materialId, long warehouseId, String lotCode, String rollCode,
                       long physicalQuantity, long reservedQuantity) {
    public long availableQuantity() { return physicalQuantity - reservedQuantity; }
}
