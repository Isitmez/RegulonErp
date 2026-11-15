package com.regulon.costing.domain;

import java.util.List;

public record CostEstimate(long id,String operationKey,long productionOrderId,long materialTotalMinor,
                           long operationTotalMinor,String currency,long createdBy,String createdAt,
                           List<MaterialCostLine> materials) {
    public CostEstimate { materials=List.copyOf(materials); }
    public long totalMinor() { return MinorMoney.add(materialTotalMinor,operationTotalMinor); }
}
