package com.regulon.scheduling.domain;

public record WorkCenterCapacity(
        WorkCenterStage stage,
        long dailyCapacityUnits,
        boolean workSaturdays,
        Long updatedBy,
        String updatedAt) {
}
