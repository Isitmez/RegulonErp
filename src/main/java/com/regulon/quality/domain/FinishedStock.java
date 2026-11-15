package com.regulon.quality.domain;

public record FinishedStock(long id, long productionOrderId, long variantId, long warehouseId,
                            long approvedQuantity, long shippedQuantity) {
    public long availableQuantity() { return approvedQuantity - shippedQuantity; }
}
