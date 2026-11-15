package com.regulon.sewing.domain;

public record SewingRecord(long id, String sewingNumber, long productionOrderId, long cuttingRecordId,
                           long receivedQuantity, long completedQuantity, long rejectedQuantity,
                           SewingStatus status, long createdBy, String createdAt) {
    public long pendingQuantity() { return receivedQuantity - completedQuantity - rejectedQuantity; }
}
