package com.regulon.scheduling.domain;

public record CapacityBottleneckRow(
        String resourceType,
        String resourceKey,
        String resourceName,
        long dailyCapacityUnits,
        long pendingUnits,
        long backlogWorkDays,
        int loadPercent,
        boolean bottleneck,
        String recommendation) {
}
