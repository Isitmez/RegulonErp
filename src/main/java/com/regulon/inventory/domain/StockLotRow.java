package com.regulon.inventory.domain;

/** A lot or roll of a material with its warehouse, owner (null = company), balances and age since its first receipt. */
public record StockLotRow(long lotId, String lotCode, String rollCode, long warehouseId, String warehouse, String owner, long onHand, long reserved,
                          String receivedAt, Integer ageDays) {
    public long available() { return onHand - reserved; }
}
