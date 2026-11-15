package com.regulon.shipment.domain;

/** Approved pieces retain their originating production/order-line and variant identity. */
public record FinishedStock(long id, long productionOrderId, long orderLineId, long orderId,
                            long variantId, long warehouseId, long approvedQuantity, long shippedQuantity) {
    public long availableQuantity() { return approvedQuantity - shippedQuantity; }
}
