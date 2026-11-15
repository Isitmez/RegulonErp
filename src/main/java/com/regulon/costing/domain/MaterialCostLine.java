package com.regulon.costing.domain;

/** Quantity is exact thousandths; unitCostMinor is the price per whole material base unit. */
public record MaterialCostLine(long materialId,long quantity,long unitCostMinor,long totalMinor) { }
