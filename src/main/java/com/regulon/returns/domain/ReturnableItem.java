package com.regulon.returns.domain;

/** A posted shipment line that the customer can still send back: {@code shipped} minus earlier {@code returned} pieces. */
public record ReturnableItem(long shipmentItemId, String shipmentNumber, String orderNumber, String customer, long productId, String productCode,
                             String productName, String size, String colour, long shipped, long returned, String postedAt) {
    public long available() { return shipped - returned; }
}
