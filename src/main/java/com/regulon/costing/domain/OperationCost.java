package com.regulon.costing.domain;

public record OperationCost(long id,String operationKey,long productionOrderId,String description,
                            long amountMinor,String currency,long actorUserId,String occurredAt) { }
