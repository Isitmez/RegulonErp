package com.regulon.shipment.domain;

import java.time.LocalDate;
import java.util.List;

/** Orders with stock ready to ship, and every shipment with its customer, delivery and packing. */
public record ShippingOverview(List<ReadyOrder> ready, List<ShipmentRow> shipments) {
    public ShippingOverview { ready = List.copyOf(ready); shipments = List.copyOf(shipments); }

    /** An order with approved stock that is not on any shipment yet ({@code unassigned}). */
    public record ReadyOrder(long orderId, String orderNumber, long customerId, String customer, LocalDate dueDate, long ordered, long shipped, long unassigned) { }

    /**
     * A shipment for the board. {@code stage} is DRAFT, IN_TRANSIT (posted, not delivered), DELIVERED or CANCELLED;
     * delivery fields are null until delivery details are entered; {@code packing} null until packing is set.
     */
    public record ShipmentRow(Shipment shipment, String orderNumber, String customer, long pieces, String stage, String receiver, String address,
                              LocalDate plannedDispatch, String deliveredAt, Packing packing, long cartons) { }
}
