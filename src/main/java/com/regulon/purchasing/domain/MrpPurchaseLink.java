package com.regulon.purchasing.domain;

/** Traceability link between an MRP calculation for a customer order/warehouse and the generated purchase order. */
public record MrpPurchaseLink(
        long purchaseOrderId,
        long customerOrderId,
        String customerOrderNumber,
        long warehouseId,
        String warehouseName,
        long createdBy,
        String createdAt) {
}
