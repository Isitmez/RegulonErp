package com.regulon.returns.domain;
/** Approved returned stock is separate from original manufactured stock and order fulfillment. */
public record ReturnRelease(long id,long returnId,long warehouseId,long variantId,long productionOrderId,
        long acceptedQuantity,long rejectedQuantity,long dispatchedQuantity,String notes,long actorId,String occurredAt) {
    public long availableQuantity(){return acceptedQuantity-dispatchedQuantity;}
}