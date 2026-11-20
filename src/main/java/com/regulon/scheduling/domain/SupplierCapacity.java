package com.regulon.scheduling.domain;

public record SupplierCapacity(
        long supplierId,
        String supplierCode,
        String supplierName,
        long dailyCapacityUnits,
        int leadBufferDays,
        Long updatedBy,
        String updatedAt) {
}
