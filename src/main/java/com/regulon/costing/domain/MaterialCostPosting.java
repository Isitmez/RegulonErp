package com.regulon.costing.domain;

import java.util.List;

public record MaterialCostPosting(long id,String operationKey,long productionOrderId,long totalMinor,
                                  String currency,long createdBy,String createdAt,List<MaterialCostLine> materials) {
    public MaterialCostPosting { materials=List.copyOf(materials); }
}
