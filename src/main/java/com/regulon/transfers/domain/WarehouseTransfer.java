package com.regulon.transfers.domain;

/** Material quantity is expressed in thousandths of the material's base unit. */
public record WarehouseTransfer(long id, String transferNumber, long sourceLotId,
        long destinationWarehouseId, long quantity, TransferStatus status,
        Long destinationLotId, long createdBy, Long dispatchedBy, Long receivedBy,
        String dispatchedAt, String receivedAt) { }
