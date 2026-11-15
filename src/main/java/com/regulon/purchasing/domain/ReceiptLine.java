package com.regulon.purchasing.domain;

public record ReceiptLine(long id, long purchaseOrderLineId, long lotId, long quantity) { }
