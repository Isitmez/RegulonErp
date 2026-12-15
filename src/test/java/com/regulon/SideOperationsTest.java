package com.regulon;

import com.regulon.common.domain.ErrorCode;
import com.regulon.cutting.domain.CuttingConsumptionInput;
import com.regulon.inventory.domain.MaterialUnit;
import com.regulon.orders.domain.OrderRegisterRow;
import com.regulon.orders.domain.OrderStatus;
import com.regulon.returns.domain.ReturnView;
import com.regulon.returns.domain.ReturnView.Stage;
import com.regulon.subcontract.domain.SubcontractStatus;
import com.regulon.support.BackendTest;
import com.regulon.transfers.domain.TransferStatus;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Read models and one-step actions behind the transfer, workshop, returns, order register and collection screens. */
class SideOperationsTest extends BackendTest {

    // ------------------------------------------------------------------ transfers

    @Test
    void transferIsCreatedAndDispatchedInOneStepWithGeneratedNumbers() {
        var data = masterData();
        long lot = receiveFabric(data, 100_000, "R1");
        long cuttingRoom = backend.warehouses().create(admin, "W-2", "Cutting room").id();

        var movable = backend.transfers().movableLots(admin);
        assertEquals(1, movable.size());
        assertEquals("F-1", movable.getFirst().materialCode());
        assertEquals(MaterialUnit.METER, movable.getFirst().unit());
        assertEquals(100_000, movable.getFirst().available());

        var sent = backend.transfers().create(admin, null, lot, cuttingRoom, 40_000, true);
        assertEquals("TR-0001", sent.transferNumber());
        assertEquals(TransferStatus.IN_TRANSIT, sent.status());
        assertEquals(60_000, backend.transfers().movableLots(admin).getFirst().available(), "dispatch takes the stock out of the source");

        var draft = backend.transfers().create(admin, " ", lot, cuttingRoom, 10_000, false);
        assertEquals("TR-0002", draft.transferNumber());
        assertEquals(TransferStatus.DRAFT, draft.status());

        fails(ErrorCode.BUSINESS_RULE, () -> backend.transfers().create(admin, null, lot, cuttingRoom, 70_000, true));
        assertEquals(2, backend.transfers().views(admin).size(), "a refused transfer leaves nothing behind");
        fails(ErrorCode.INVALID_INPUT, () -> backend.transfers().create(admin, " ", lot, cuttingRoom, 1_000));

        assertEquals("TR-0001", backend.transfers().views(admin).getFirst().transfer().transferNumber(), "transfers on the road come first");
        backend.transfers().receive(admin, sent.id());
        var views = backend.transfers().views(admin);
        assertEquals(List.of("TR-0002", "TR-0001"), views.stream().map(v -> v.transfer().transferNumber()).toList());
        var received = views.get(1);
        assertEquals("W-1 · Main", received.fromWarehouse());
        assertEquals("W-2 · Cutting room", received.toWarehouse());
        assertEquals("LOT", received.lotCode());
        assertEquals("R1", received.rollCode());
        assertEquals("Fabric", received.materialName());
        assertNull(received.owner());
        assertTrue(backend.transfers().movableLots(admin).stream().anyMatch(l -> l.warehouseId() == cuttingRoom && l.available() == 40_000),
                "received stock can move on from the new warehouse");
    }

    // ------------------------------------------------------------------ subcontracting

    @Test
    void workshopJobStartsFromInProgressSewingInOneStep() {
        var started = startedProduction(10);
        var data = started.order().data();
        var cut = backend.cutting().create(admin, "CUT-1", started.production(), 10);
        var allocation = backend.cutting().allocate(admin, cut.id(), started.lot(), 15_000);
        backend.cutting().complete(admin, key(), cut.id(), 10, List.of(new CuttingConsumptionInput(allocation.id(), 15_000, 0)));
        var sew = backend.sewing().receive(admin, "SEW-1", cut.id(), 10);

        var candidate = backend.subcontract().candidates(admin).getFirst();
        assertEquals(sew.id(), candidate.sewingRecordId());
        assertEquals("SO-1", candidate.orderNumber());
        assertEquals("M", candidate.size());
        assertEquals(10, candidate.pending());
        assertEquals(10, candidate.available());

        var due = LocalDate.now().plusDays(3);
        fails(ErrorCode.BUSINESS_RULE, () -> backend.subcontract().start(admin, null, sew.id(), data.supplier(), 11, due, 5_000, true));
        assertTrue(backend.subcontract().views(admin).isEmpty(), "a refused start leaves no job");

        var job = backend.subcontract().start(admin, null, sew.id(), data.supplier(), 6, due, 6_000, true);
        assertEquals("SUB-0001", job.jobNumber());
        assertEquals(SubcontractStatus.SENT, job.status());
        assertEquals(sew.id(), backend.subcontract().linkedSewing(admin, job.id()).getAsLong());
        assertEquals(4, backend.subcontract().candidates(admin).getFirst().available());

        var draft = backend.subcontract().start(admin, null, sew.id(), data.supplier(), 4, due.plusDays(1), 4_000, false);
        assertEquals("SUB-0002", draft.jobNumber());
        assertEquals(SubcontractStatus.DRAFT, draft.status());
        assertTrue(backend.subcontract().candidates(admin).isEmpty(), "every pending piece is with a workshop");

        backend.subcontract().receive(admin, key(), job.id(), 5, 1);
        var view = backend.subcontract().views(admin).stream().filter(v -> v.job().id() == job.id()).findFirst().orElseThrow();
        assertEquals(SubcontractStatus.RECEIVED, view.job().status());
        assertEquals("PR-1", view.productionNumber());
        assertEquals("Customer One", view.customer());
        assertEquals("Supplier", view.supplier());
        assertEquals("SEW-1", view.sewingNumber());
        assertEquals("P-1", view.productCode());
        assertEquals(1, view.receipts());
        assertFalse(view.costPosted());
        assertEquals(draft.id(), backend.subcontract().views(admin).getFirst().job().id(), "open jobs come first");

        backend.subcontract().postCost(admin, job.id());
        assertTrue(backend.subcontract().views(admin).stream().filter(v -> v.job().id() == job.id()).findFirst().orElseThrow().costPosted());
    }

    // ------------------------------------------------------------------ returns

    private record Shipped(SewnProduction sewn, long order, long item) { }

    private Shipped shipped(long quantity) {
        var sewn = sewnProduction(quantity);
        var data = sewn.started().order().data();
        long order = sewn.started().order().order();
        var inspection = backend.quality().createInspection(admin, "QC-1", sewn.sewing(), data.warehouse(), quantity);
        backend.quality().decide(admin, key(), inspection.id(), quantity, 0, null);
        var shipment = backend.shipments().create(admin, "SH-1", order);
        var stock = backend.shipments().availableStock(admin, order).getFirst();
        var item = backend.shipments().addItem(admin, shipment.id(), stock.id(), quantity);
        backend.shipments().post(admin, key(), shipment.id());
        return new Shipped(sewn, order, item.id());
    }

    private ReturnView view(long returnId) {
        return backend.returns().views(admin).stream().filter(v -> v.record().id() == returnId).findFirst().orElseThrow();
    }

    @Test
    void returnsBoardFollowsEveryStageWithGeneratedNumbers() {
        var shipped = shipped(10);
        var data = shipped.sewn().started().order().data();
        var returnable = backend.returns().returnable(admin);
        assertEquals(1, returnable.size());
        assertEquals("SH-1", returnable.getFirst().shipmentNumber());
        assertEquals(10, returnable.getFirst().available());

        var first = backend.returns().receive(admin, null, shipped.item(), 4, "Open seam");
        assertEquals("RET-0001", first.returnNumber());
        assertEquals(6, backend.returns().returnable(admin).getFirst().available());
        var second = backend.returns().receive(admin, "", shipped.item(), 6, "Wrong size");
        assertEquals("RET-0002", second.returnNumber());
        assertTrue(backend.returns().returnable(admin).isEmpty(), "everything shipped has come back");

        var opened = view(first.id());
        assertEquals(Stage.RECEIVED, opened.stage());
        assertEquals("SO-1", opened.orderNumber());
        assertEquals("Customer One", opened.customer());
        assertEquals("P-1", opened.productCode());
        assertEquals("M", opened.size());
        assertEquals("BLUE", opened.colour());
        assertNotNull(opened.receivedAt());

        backend.returns().startRework(admin, first.id(), "Resew");
        assertEquals(Stage.REWORK, view(first.id()).stage());
        backend.returns().resolve(admin, first.id(), false, "Done");
        assertEquals(Stage.AWAITING_QC, view(first.id()).stage());
        var release = backend.returns().release(admin, first.id(), data.warehouse(), 3, 1, "Checked");
        var ready = view(first.id());
        assertEquals(Stage.READY_TO_REPLACE, ready.stage());
        assertEquals(3, ready.accepted());
        assertEquals(1, ready.rejected());
        assertEquals(3, ready.replaceable());

        var partial = backend.returns().dispatchReplacement(admin, release.id(), null, 2, "Buyer", "Istanbul");
        assertEquals("RPL-0001", partial.number());
        assertEquals(Stage.REPLACING, view(first.id()).stage());
        assertEquals("RPL-0001", view(first.id()).openDispatchNumber());
        backend.returns().markReplacementDelivered(admin, partial.id());
        assertEquals(Stage.READY_TO_REPLACE, view(first.id()).stage(), "one approved piece still to send");
        var rest = backend.returns().dispatchReplacement(admin, release.id(), " ", 1, "Buyer", "Istanbul");
        assertEquals("RPL-0002", rest.number());
        backend.returns().markReplacementDelivered(admin, rest.id());
        var closed = view(first.id());
        assertEquals(Stage.CLOSED, closed.stage());
        assertEquals(3, closed.replacedDelivered());
        assertNull(closed.openDispatchId());

        backend.returns().resolve(admin, second.id(), true, "Not repairable");
        assertEquals(Stage.SCRAPPED, view(second.id()).stage());
    }

    // ------------------------------------------------------------------ order register

    @Test
    void orderRegisterShowsPiecesProgressAndLateness() {
        var shipped = shipped(10);
        var data = shipped.sewn().started().order().data();
        var draft = backend.orders().create(admin, "SO-2", data.customer());
        backend.orders().addLine(admin, draft.id(), data.variant(), 25);

        var rows = backend.orders().register(admin);
        assertEquals(List.of("SO-2", "SO-1"), rows.stream().map(r -> r.order().orderNumber()).toList(), "newest first");
        OrderRegisterRow done = rows.get(1);
        assertEquals(OrderStatus.FULFILLED, done.order().status());
        assertEquals("Customer One", done.customer());
        assertEquals(1, done.lines());
        assertEquals(1, done.products());
        assertEquals(10, done.pieces());
        assertEquals(10, done.approved());
        assertEquals(10, done.shipped());
        assertEquals(0, done.remaining());
        assertFalse(done.open());

        OrderRegisterRow open = rows.getFirst();
        assertNull(open.dueDate());
        assertNull(open.valueBaseMinor(), "unpriced lines give no value");
        assertEquals(25, open.pieces());
        assertEquals(25, open.remaining());
        assertFalse(open.late(LocalDate.now()));

        backend.fulfillment().scheduleOrder(admin, draft.id(), LocalDate.now().minusDays(2));
        assertTrue(backend.orders().register(admin).getFirst().late(LocalDate.now()));
    }

    // ------------------------------------------------------------------ collections

    @Test
    void modelsShowTheirProductRangeAndOpenDemand() {
        var order = confirmedOrder(40);
        var data = order.data();
        backend.products().createVariant(admin, data.product(), "P-1-L", "L", "BLUE");
        backend.products().createVariant(admin, data.product(), "P-1-M-RED", "M", "RED");
        var summer = backend.collections().createCollection(admin, "SS27", "Summer", "Spring/Summer 2027");
        backend.collections().createModel(admin, "M-1", "Tee", summer.id(), data.product(), "Jersey");
        backend.collections().createModel(admin, "M-2", "Hoodie", summer.id(), null, "In development");
        backend.collections().createModel(admin, "M-0", "Loose idea", null, null, "Sketch");

        var views = backend.collections().modelViews(admin);
        assertEquals(List.of("M-1", "M-2", "M-0"), views.stream().map(v -> v.model().code()).toList(), "by collection, unassigned last");
        var tee = views.getFirst();
        assertEquals("P-1", tee.productCode());
        assertEquals(3, tee.variants());
        assertEquals(2, tee.sizes());
        assertEquals(2, tee.colours());
        assertEquals(40, tee.openPieces());
        assertEquals(1, tee.openOrders());
        assertEquals(0, tee.shippedPieces());
        var hoodie = views.get(1);
        assertNull(hoodie.productCode());
        assertEquals(0, hoodie.variants());
        assertEquals(0, hoodie.openPieces());
    }
}
