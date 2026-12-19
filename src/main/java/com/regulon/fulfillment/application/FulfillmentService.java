package com.regulon.fulfillment.application;

import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.fulfillment.domain.Fulfillment.Delivery;
import com.regulon.fulfillment.domain.Fulfillment.Event;
import com.regulon.fulfillment.domain.Fulfillment.Schedule;
import com.regulon.fulfillment.persistence.FulfillmentRepository;
import com.regulon.security.application.Authorization;
import com.regulon.security.domain.Permission;
import com.regulon.security.domain.Session;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import static com.regulon.masterdata.domain.MasterDataValidation.*;

/** Order due dates, delivery instructions and confirmation, overdue tracking and the per-order timeline. */
public final class FulfillmentService implements FulfillmentServiceApi {
    private final TransactionManager tx;
    private final Authorization auth;
    private final FulfillmentRepository repo;

    public FulfillmentService(TransactionManager tx, Authorization auth, FulfillmentRepository repo) {
        this.tx = Objects.requireNonNull(tx);
        this.auth = Objects.requireNonNull(auth);
        this.repo = Objects.requireNonNull(repo);
    }

    // ------------------------------------------------------------------ due dates

    public Schedule scheduleOrder(Session s, long orderId, LocalDate date) {
        id(orderId); date(date);
        return tx.inTransaction(c -> {
            long actor = auth.require(c, s, Permission.MANAGE_ORDERS);
            String state = repo.orderStatus(c, orderId);
            exists(state);
            if (state.equals("CANCELLED") || state.equals("FULFILLED")) rule("Closed orders cannot be rescheduled");
            repo.schedule(c, orderId, date);
            repo.audit(c, orderId, null, "DUE_DATE_CHANGED", date.toString(), actor);
            return new Schedule(orderId, date);
        });
    }

    public Optional<Schedule> schedule(Session s, long orderId) {
        id(orderId);
        return tx.inTransaction(c -> {
            auth.require(c, s, Permission.READ_OPERATIONS);
            exists(repo.orderStatus(c, orderId));
            return repo.schedule(c, orderId);
        });
    }

    public List<Schedule> overdue(Session s, LocalDate asOf, int limit, int offset) {
        date(asOf); page(limit, offset);
        return tx.inTransaction(c -> {
            auth.require(c, s, Permission.READ_OPERATIONS);
            return repo.overdue(c, asOf, limit, offset);
        });
    }

    // ------------------------------------------------------------------ delivery

    public Delivery configureDelivery(Session s, long shipmentId, String receiver, String address, LocalDate plannedDispatch) {
        id(shipmentId);
        String to = required(receiver, "Receiver", 200), where = required(address, "Address", 1000);
        date(plannedDispatch);
        return tx.inTransaction(c -> {
            long actor = auth.require(c, s, Permission.MANAGE_SHIPMENTS);
            var shipment = repo.shipment(c, shipmentId);
            exists(shipment);
            if (shipment.status().equals("CANCELLED")) rule("Cancelled shipment cannot be changed");
            if (repo.delivery(c, shipmentId).map(Delivery::delivered).orElse(false)) rule("Delivered shipment cannot be changed");
            repo.delivery(c, shipmentId, to, where, plannedDispatch);
            repo.audit(c, shipment.orderId(), shipmentId, "DELIVERY_DETAILS_CHANGED", Long.toString(shipmentId), actor);
            return repo.delivery(c, shipmentId).orElseThrow();
        });
    }

    public Delivery markDelivered(Session s, long shipmentId) {
        id(shipmentId);
        return tx.inTransaction(c -> {
            long actor = auth.require(c, s, Permission.MANAGE_SHIPMENTS);
            var shipment = repo.shipment(c, shipmentId);
            exists(shipment);
            if (!shipment.status().equals("POSTED")) rule("Only posted shipments can be delivered");
            var delivery = repo.delivery(c, shipmentId).orElseThrow(() -> new RegulonException(ErrorCode.BUSINESS_RULE, "Configure delivery details first"));
            if (delivery.delivered()) throw new RegulonException(ErrorCode.DUPLICATE_OPERATION, "Shipment already delivered");
            repo.delivered(c, shipmentId);
            repo.audit(c, shipment.orderId(), shipmentId, "DELIVERED", Long.toString(shipmentId), actor);
            return repo.delivery(c, shipmentId).orElseThrow();
        });
    }

    public Optional<Delivery> delivery(Session s, long shipmentId) {
        id(shipmentId);
        return tx.inTransaction(c -> {
            auth.require(c, s, Permission.READ_OPERATIONS);
            exists(repo.shipment(c, shipmentId));
            return repo.delivery(c, shipmentId);
        });
    }

    // ------------------------------------------------------------------ timeline

    public List<Event> timeline(Session s, long orderId, int limit, int offset) {
        id(orderId); page(limit, offset);
        return tx.inTransaction(c -> {
            auth.require(c, s, Permission.READ_OPERATIONS);
            exists(repo.orderStatus(c, orderId));
            return repo.timeline(c, orderId, limit, offset);
        });
    }

    // ------------------------------------------------------------------ validation (this module allows pages of up to 500)

    private static void date(LocalDate value) {
        if (value == null || value.getYear() < 1 || value.getYear() > 9999) throw new RegulonException(ErrorCode.INVALID_INPUT, "Valid date required");
    }

    private static void page(int limit, int offset) {
        if (limit < 1 || limit > 500 || offset < 0) throw new RegulonException(ErrorCode.INVALID_INPUT, "Invalid page");
    }

    private static void exists(Object value) {
        if (value == null) throw new RegulonException(ErrorCode.NOT_FOUND, "Record not found");
    }

    private static void rule(String message) { throw new RegulonException(ErrorCode.BUSINESS_RULE, message); }
}
