package com.regulon.shipment.domain;

/** A shipment item with the style, colour and size it carries. */
public record ShipmentLine(long itemId, long finishedStockId, long orderLineId, long variantId, long productId, String productCode,
                           String productName, String sku, String size, String colour, long quantity) { }
