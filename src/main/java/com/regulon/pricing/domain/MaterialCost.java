package com.regulon.pricing.domain;

/** Current base-currency cost of one base unit (metre, kilogram or piece) of a material. */
public record MaterialCost(long materialId, long unitCostMinor, CostSource source, String reference, String updatedAt) { }
