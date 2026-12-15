package com.regulon.returns.domain;

/**
 * A return with where it came from (shipment, order, customer, garment), its quality release and replacements.
 * {@code releaseId} is null until quality has classified the reworked pieces; {@code openDispatchId} is the newest
 * replacement still on its way; {@code receiver}/{@code address} are the original shipment's delivery details, if any.
 */
public record ReturnView(ReturnRecord record, String shipmentNumber, long orderId, String orderNumber, String customer, long productId,
                         String productCode, String productName, String size, String colour, String receivedAt, String updatedAt,
                         Long releaseId, long accepted, long rejected, long replaced, long replacedDelivered,
                         Long openDispatchId, String openDispatchNumber, String receiver, String address) {

    /** Where the return stands, from receipt to closure. */
    public enum Stage { RECEIVED, REWORK, AWAITING_QC, READY_TO_REPLACE, REPLACING, CLOSED, SCRAPPED }

    public Stage stage() {
        return switch (record.status()) {
            case RECEIVED -> Stage.RECEIVED;
            case REWORK -> Stage.REWORK;
            case SCRAPPED -> Stage.SCRAPPED;
            case RESOLVED -> releaseId == null ? Stage.AWAITING_QC
                    : openDispatchId != null ? Stage.REPLACING
                    : replaced < accepted ? Stage.READY_TO_REPLACE : Stage.CLOSED;
        };
    }

    /** Approved pieces not yet sent back to the customer. */
    public long replaceable() { return Math.max(0, accepted - replaced); }
}
