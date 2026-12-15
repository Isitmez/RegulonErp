package com.regulon.inventory.domain;

/**
 * A stock movement as people read it: the source (purchase receipt, cutting, stock count, transfer …) derived from the
 * operation key, signed changes of physical and reserved stock, the lot and who posted it.
 */
public record StockMovementRow(long id, String occurredAt, String kind, String source, long physicalDelta, long reservedDelta, String lotCode,
                               String rollCode, String warehouse, String actor, String operationKey) {

    /** Readable source of a movement from its operation key. */
    public static String source(String operationKey, String kind) {
        String key = operationKey == null ? "" : operationKey;
        if (key.startsWith("PO_RECEIPT:")) return "Purchase receipt";
        if (key.startsWith("CUT_ALLOC:")) return "Reserved for cutting";
        if (key.startsWith("CUT_CONSUME:")) return "Cutting";
        if (key.startsWith("CUT_RELEASE:")) return "Returned from cutting";
        if (key.startsWith("CUT_CANCEL:")) return "Cutting cancelled";
        if (key.startsWith("COUNT:")) return "Stock count";
        if (key.startsWith("transfer-dispatch-")) return "Transfer out";
        if (key.startsWith("transfer-receipt-")) return "Transfer in";
        return switch (kind) {
            case "RECEIPT" -> "Receipt";
            case "CONSUMPTION" -> "Issue";
            case "RESERVE" -> "Reservation";
            case "RELEASE" -> "Reservation released";
            default -> "Reserved stock used";
        };
    }
}
