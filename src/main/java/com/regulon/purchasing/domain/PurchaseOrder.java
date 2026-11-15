package com.regulon.purchasing.domain;

import java.util.List;

public record PurchaseOrder(long id, String orderNumber, long supplierId, PurchaseStatus status,
                            List<PurchaseOrderLine> lines) {
    public PurchaseOrder { lines = List.copyOf(lines); }
}
