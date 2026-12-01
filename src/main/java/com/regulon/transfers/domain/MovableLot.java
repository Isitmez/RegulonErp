package com.regulon.transfers.domain;

import com.regulon.inventory.domain.MaterialUnit;

/** A stock lot with unreserved quantity that can be sent to another warehouse; quantities in thousandths. */
public record MovableLot(long lotId, long materialId, String materialCode, String materialName, MaterialUnit unit, String lotCode, String rollCode,
                         long warehouseId, String warehouse, Long ownerId, String owner, long available) { }
