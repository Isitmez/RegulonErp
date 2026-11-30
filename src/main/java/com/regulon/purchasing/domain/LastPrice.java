package com.regulon.purchasing.domain;

/** The most recent price of a material from a supplier, in that purchase order's currency. */
public record LastPrice(long materialId, String currency, long unitPriceMinor, String orderNumber) { }
