package com.regulon.sewing.domain;

public record SewingProgress(long id, String operationKey, long sewingRecordId, long completedQuantity,
                             long rejectedQuantity, String rejectionReason, long actorUserId, String occurredAt) { }
