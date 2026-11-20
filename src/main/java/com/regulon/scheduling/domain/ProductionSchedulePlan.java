package com.regulon.scheduling.domain;

import java.time.LocalDate;

public record ProductionSchedulePlan(
        long productionOrderId,
        String productionNumber,
        long customerOrderId,
        String customerOrderNumber,
        long quantity,
        long remainingCutUnits,
        long remainingInHouseSewingUnits,
        long remainingSubcontractUnits,
        long remainingQualityUnits,
        LocalDate cuttingStart,
        LocalDate cuttingEnd,
        LocalDate sewingStart,
        LocalDate sewingEnd,
        LocalDate qualityStart,
        LocalDate qualityEnd,
        LocalDate plannedStart,
        LocalDate plannedEnd,
        LocalDate orderDueDate,
        long delayDays,
        String bottleneckStage) {
}
