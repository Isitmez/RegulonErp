package com.regulon.materials.domain;

/** All quantities are exact thousandths of the material's registered unit. */
public record MaterialRequirement(long materialId, long requiredQty, long availableQty, long shortageQty) { }
