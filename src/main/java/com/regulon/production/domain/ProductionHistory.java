package com.regulon.production.domain;

public record ProductionHistory(long id, long productionOrderId, ProductionStatus fromStatus,
                                ProductionStatus toStatus, long actorUserId, String occurredAt) { }
