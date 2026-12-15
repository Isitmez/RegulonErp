package com.regulon.shipment;

import com.regulon.common.domain.ErrorCode;
import com.regulon.security.domain.Role;
import com.regulon.shipment.domain.Packing;
import com.regulon.shipment.domain.ShipmentStatus;
import com.regulon.support.BackendTest;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ShippingTest extends BackendTest {

    private record Ready(SewnProduction sewn, long order, long stock) { }

    /** An order of 100 pieces with 95 quality-approved pieces in stock. */
    private Ready ready() {
        var sewn = sewnProduction(100);
        var data = sewn.started().order().data();
        var inspection = backend.quality().createInspection(admin, "QC-1", sewn.sewing(), data.warehouse(), 100);
        backend.quality().decide(admin, key(), inspection.id(), 95, 5, "Holes");
        long order = sewn.started().order().order();
        return new Ready(sewn, order, backend.shipments().availableStock(admin, order).getFirst().id());
    }

    private static Packing packing(int perCarton) { return new Packing(perCarton, 12_500L, 11_000L, "Aras Kargo", null); }

    @Test
    void packingCountsCartonsPerLine() {
        var p = new Packing(25, null, null, null, null);
        assertEquals(0, p.cartons(0)); assertEquals(1, p.cartons(25)); assertEquals(3, p.cartons(51));
        fails(ErrorCode.INVALID_INPUT, () -> new Packing(0, null, null, null, null));
        fails(ErrorCode.INVALID_INPUT, () -> new Packing(10, 1_000L, 2_000L, null, null));
    }

    @Test
    void prepareCreatesADraftWithItemsAndPackingAndReservesItForTheBoard() {
        var r = ready();
        var shippable = backend.shipments().shippable(admin, r.order());
        assertEquals(1, shippable.size());
        assertEquals(95, shippable.getFirst().available()); assertEquals(100, shippable.getFirst().lineRemaining()); assertEquals(95, shippable.getFirst().suggested());
        assertEquals("P-1-M", shippable.getFirst().sku());

        var shipment = backend.shipments().prepare(admin, "SHP-1", r.order(), Map.of(r.stock(), 60L), packing(25));
        assertEquals(ShipmentStatus.DRAFT, shipment.status());
        assertEquals(60, shipment.items().getFirst().quantity());
        assertEquals(packing(25), backend.shipments().packing(admin, shipment.id()).orElseThrow());
        assertEquals(35, backend.shipments().shippable(admin, r.order()).getFirst().suggested(), "the draft holds 60 pieces");

        var overview = backend.shipments().overview(admin);
        assertEquals(35, overview.ready().getFirst().unassigned());
        var row = overview.shipments().getFirst();
        assertEquals("DRAFT", row.stage()); assertEquals(60, row.pieces()); assertEquals(3, row.cartons());
        assertEquals("Customer One", row.customer());
        assertEquals("P-1-M", backend.shipments().lines(admin, shipment.id()).getFirst().sku());

        fails(ErrorCode.BUSINESS_RULE, () -> backend.shipments().prepare(admin, "SHP-2", r.order(), Map.of(r.stock(), 40L), packing(25)));
        fails(ErrorCode.INVALID_INPUT, () -> backend.shipments().prepare(admin, "SHP-2", r.order(), Map.of(r.stock(), 0L), packing(25)));
        assertEquals(1, backend.shipments().list(admin).size(), "rejected preparations create nothing");
    }

    @Test
    void shipmentsMoveFromDraftToInTransitToDelivered() {
        var r = ready();
        var shipment = backend.shipments().prepare(admin, "SHP-1", r.order(), Map.of(r.stock(), 95L), packing(50));
        backend.fulfillment().configureDelivery(admin, shipment.id(), "Customer One DC", "Istanbul", LocalDate.now());
        backend.shipments().post(admin, key(), shipment.id());
        assertEquals("IN_TRANSIT", backend.shipments().overview(admin).shipments().getFirst().stage());
        assertTrue(backend.shipments().overview(admin).ready().isEmpty(), "nothing left to ship");
        backend.shipments().savePacking(admin, shipment.id(), new Packing(50, 12_500L, 11_000L, "Aras Kargo", "AR123456"));
        backend.fulfillment().markDelivered(admin, shipment.id());
        var row = backend.shipments().overview(admin).shipments().getFirst();
        assertEquals("DELIVERED", row.stage()); assertEquals("Customer One DC", row.receiver());
        assertEquals("AR123456", row.packing().tracking()); assertEquals(2, row.cartons());
    }

    @Test
    void cancelledShipmentsKeepTheirPacking() {
        var r = ready();
        var shipment = backend.shipments().prepare(admin, "SHP-1", r.order(), Map.of(r.stock(), 10L), packing(10));
        backend.shipments().cancel(admin, shipment.id());
        fails(ErrorCode.BUSINESS_RULE, () -> backend.shipments().savePacking(admin, shipment.id(), packing(5)));
        assertEquals("CANCELLED", backend.shipments().overview(admin).shipments().getFirst().stage());
        assertEquals(95, backend.shipments().shippable(admin, r.order()).getFirst().suggested(), "cancelled drafts hold nothing");
    }

    @Test
    void viewersCannotPrepareShipments() {
        var r = ready();
        var viewer = user("viewer", Role.VIEWER);
        fails(ErrorCode.AUTHORIZATION, () -> backend.shipments().prepare(viewer, "SHP-1", r.order(), Map.of(r.stock(), 10L), packing(10)));
        assertEquals(1, backend.shipments().overview(viewer).ready().size());
    }
}
