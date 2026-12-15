package com.regulon.reporting.domain;

import com.regulon.inventory.domain.MaterialUnit;

/**
 * Where a lot or roll went: a cutting batch that consumed it, with the work order, customer order and garment, gross
 * consumption and waste. {@code cutAt} is null for batches completed before completion times were kept. {@code shade} is
 * the lot shade ("" when none) and {@code mixedShade} the approval reason when this lot was cut as an approved mixed shade.
 */
public record LotUsage(String lotCode, String rollCode, String materialCode, String materialName, MaterialUnit unit, String warehouse,
                       String cuttingNumber, String productionNumber, String orderNumber, String customer, String productCode, String size,
                       String colour, long gross, long waste, String cutAt,
                       String shade, String mixedShade) { }
