package com.regulon.shipment.domain;

public record ShipmentItem(long id, long shipmentId, long finishedStockId, long quantity) { }
