package com.regulon.purchasing.domain;

/** Material quantities use scale 1000: 1000 equals one base material unit. */
public record PurchaseOrderLine(long id, long purchaseOrderId, long materialId, long quantity, long receivedQuantity) { }
