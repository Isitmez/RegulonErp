package com.regulon.reporting.domain;

public record OrderFulfillmentLine(long orderLineId,long variantId,String sku,long orderedQuantity,
                                   long shippedQuantity,long remainingQuantity) { }
