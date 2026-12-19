package com.regulon.shipment.application;

import com.regulon.security.domain.Session;
import com.regulon.shipment.domain.*;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public interface ShipmentServiceApi {
    Shipment create(Session session,String shipmentNumber,long orderId);
    ShipmentItem addItem(Session session,long shipmentId,long stockId,long quantity);
    ShipmentItem updateItem(Session session,long shipmentId,long itemId,long quantity);
    Shipment removeItem(Session session,long shipmentId,long itemId);
    Shipment post(Session session,String operationKey,long shipmentId);
    List<ShippableStock> shippable(Session session,long orderId);
    Shipment prepare(Session session,String shipmentNumber,long orderId,Map<Long,Long> items,Packing packing);
    Packing savePacking(Session session,long shipmentId,Packing packing);
    Optional<Packing> packing(Session session,long shipmentId);
    List<ShipmentLine> lines(Session session,long shipmentId);
    ShippingOverview overview(Session session);
    Shipment cancel(Session session,long shipmentId);
    Shipment get(Session session,long shipmentId);
    List<Shipment> list(Session session);
    List<Shipment> list(Session session,Long orderId,int limit,int offset);
    FinishedStock finishedStock(Session session,long stockId);
    List<FinishedStock> availableStock(Session session,long orderId);
    List<FinishedStock> availableStock(Session session,long orderId,int limit,int offset);
}
