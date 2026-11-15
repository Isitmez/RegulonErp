package com.regulon.shipment.domain;

import java.util.List;

public record Shipment(long id, String shipmentNumber, long orderId, ShipmentStatus status,
                       String operationKey, long createdBy, String createdAt, String postedAt,
                       List<ShipmentItem> items) {
    public Shipment { items = List.copyOf(items); }
}
