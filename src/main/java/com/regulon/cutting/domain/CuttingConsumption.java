package com.regulon.cutting.domain;

public record CuttingConsumption(long id, long cuttingRecordId, long allocationId, long grossQty, long wasteQty) {
    public long usefulQuantity() { return grossQty - wasteQty; }
}
