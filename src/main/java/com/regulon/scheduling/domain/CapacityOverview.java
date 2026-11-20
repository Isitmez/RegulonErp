package com.regulon.scheduling.domain;

import java.util.List;

public record CapacityOverview(
        List<WorkCenterCapacity> workCenters,
        List<SupplierCapacity> supplierCapacities,
        List<CapacityBottleneckRow> bottleneckRows,
        List<ProductionSchedulePlan> schedulePlans,
        String primaryBottleneckName,
        long maxBacklogDays) {
    public CapacityOverview {
        workCenters = List.copyOf(workCenters);
        supplierCapacities = List.copyOf(supplierCapacities);
        bottleneckRows = List.copyOf(bottleneckRows);
        schedulePlans = List.copyOf(schedulePlans);
    }
}
