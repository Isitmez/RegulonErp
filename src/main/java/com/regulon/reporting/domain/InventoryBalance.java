package com.regulon.reporting.domain;

import com.regulon.inventory.domain.MaterialUnit;

public record InventoryBalance(long materialId,String materialCode,String materialName,MaterialUnit unit,
                                long warehouseId,long physicalQuantity,long reservedQuantity,long availableQuantity) { }
