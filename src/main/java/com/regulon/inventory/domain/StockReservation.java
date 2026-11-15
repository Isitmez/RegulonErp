package com.regulon.inventory.domain;

public record StockReservation(long id, String reference, long lotId, long quantity,
                               long remainingQuantity, String status, long createdBy, String createdAt) { }
