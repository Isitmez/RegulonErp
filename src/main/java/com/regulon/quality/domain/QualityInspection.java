package com.regulon.quality.domain;

public record QualityInspection(long id, String inspectionNumber, long sewingRecordId,
                                long productionOrderId, long warehouseId, long inspectedQuantity,
                                long acceptedQuantity, long rejectedQuantity, InspectionStatus status,
                                long createdBy, String createdAt) {
    public long pendingQuantity() { return inspectedQuantity - acceptedQuantity - rejectedQuantity; }
}
