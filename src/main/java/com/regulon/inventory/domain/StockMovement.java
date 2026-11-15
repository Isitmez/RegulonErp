package com.regulon.inventory.domain;

public record StockMovement(long id, String operationKey, long lotId, String kind, long quantity,
                            long physicalDelta, long reservedDelta, Long reservationId,
                            long actorUserId, String occurredAt) { }
