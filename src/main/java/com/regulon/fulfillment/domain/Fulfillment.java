package com.regulon.fulfillment.domain;
import java.time.LocalDate;
public final class Fulfillment {
    private Fulfillment() { }
    public record Schedule(long orderId, LocalDate dueDate) { }
    public record Delivery(long shipmentId, String receiver, String address, LocalDate plannedDispatch, String deliveredAt) {
        public boolean delivered() { return deliveredAt != null; }
    }
    public record Event(String occurredAt, String source, String event, String detail, long actorId, String actorName) {
        public Event(String occurredAt, String source, String event, String detail, long actorId) {
            this(occurredAt, source, event, detail, actorId, null);
        }
        public String actorDisplay() {
            return actorName == null || actorName.isBlank() ? "#" + actorId : "#" + actorId + " · " + actorName;
        }
    }
}
