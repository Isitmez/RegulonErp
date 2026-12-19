package com.regulon.fulfillment.application;

import com.regulon.fulfillment.domain.Fulfillment.Delivery;
import com.regulon.fulfillment.domain.Fulfillment.Event;
import com.regulon.fulfillment.domain.Fulfillment.Schedule;
import com.regulon.security.domain.Session;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface FulfillmentServiceApi {
    Schedule scheduleOrder(Session s, long orderId, LocalDate date);
    Optional<Schedule> schedule(Session s, long orderId);
    List<Schedule> overdue(Session s, LocalDate asOf, int limit, int offset);
    Delivery configureDelivery(Session s, long shipmentId, String receiver, String address, LocalDate plannedDispatch);
    Delivery markDelivered(Session s, long shipmentId);
    Optional<Delivery> delivery(Session s, long shipmentId);
    List<Event> timeline(Session s, long orderId, int limit, int offset);
}
