package com.regulon.quality.domain;

public record QualityDecision(long id, String operationKey, long inspectionId, long acceptedQuantity,
                              long rejectedQuantity, String rejectionReason, long actorUserId, String occurredAt) { }
