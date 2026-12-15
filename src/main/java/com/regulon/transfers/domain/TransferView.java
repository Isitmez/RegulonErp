package com.regulon.transfers.domain;

import com.regulon.inventory.domain.MaterialUnit;

/**
 * A transfer with what moves and where: material, lot/roll and the two warehouses (as "CODE · Name").
 * {@code owner} is the customer for customer-owned (fason) stock, otherwise null.
 */
public record TransferView(WarehouseTransfer transfer, String materialCode, String materialName, MaterialUnit unit, String lotCode, String rollCode,
                           String fromWarehouse, String toWarehouse, String owner, String createdBy) { }
