package com.regulon.subcontract.domain;

/**
 * A workshop job with its production, order, garment and workshop names. {@code sewingNumber} is null until a sewing
 * record is linked; {@code receipts} counts posted workshop receipts.
 */
public record SubcontractView(SubcontractJob job, String productionNumber, String orderNumber, String customer, long productId, String productCode,
                              String productName, String size, String colour, String supplier, String sewingNumber, int receipts, boolean costPosted) { }
