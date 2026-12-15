package com.regulon.shipment.domain;

/**
 * Approved stock of an order line that can still be shipped: {@code available} approved pieces not shipped yet,
 * {@code inDrafts} already put on draft shipments, and {@code lineRemaining} pieces of the order line not shipped yet.
 */
public record ShippableStock(long finishedStockId, long orderLineId, long variantId, long productId, String productCode, String productName,
                             String sku, String size, String colour, long available, long inDrafts, long lineRemaining) {
    /** What a new shipment can take: free approved stock, never more than the line still needs. */
    public long suggested() { return Math.max(0, Math.min(available - inDrafts, lineRemaining - inDrafts)); }
}
