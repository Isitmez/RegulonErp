package com.regulon.cutting.domain;

import java.util.List;

public record CuttingRecord(long id, String cuttingNumber, long productionOrderId,
                            long plannedQuantity, long completedQuantity, CuttingStatus status,
                            String operationKey, long createdBy, String createdAt,
                            List<CuttingAllocation> allocations, List<CuttingConsumption> consumptions) {
    public CuttingRecord {
        allocations = List.copyOf(allocations);
        consumptions = List.copyOf(consumptions);
    }
}
