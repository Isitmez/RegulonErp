package com.regulon.purchasing.domain;

import java.util.List;

public record GoodsReceipt(long id, String receiptKey, long purchaseOrderId, long warehouseId,
                           long actorUserId, String receivedAt, List<ReceiptLine> lines) {
    public GoodsReceipt { lines = List.copyOf(lines); }
}
