package com.regulon.production;

import com.regulon.common.domain.ErrorCode;
import com.regulon.cutting.domain.CuttingConsumptionInput;
import com.regulon.cutting.domain.CuttingStatus;
import com.regulon.materials.domain.BomComponentInput;
import com.regulon.orders.domain.OrderStatus;
import com.regulon.production.domain.ProductionStatus;
import com.regulon.shipment.domain.ShipmentStatus;
import com.regulon.support.BackendTest;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Production planning, cutting, sewing, quality, costing and shipment rules. */
class ProductionFlowTest extends BackendTest {

    // ------------------------------------------------------------------ planning & requirements

    @Test
    void requirementsCompareBomWithStock() {
        var order = confirmedOrder(100);
        var data = order.data();
        var bom = backend.boms().createVersion(admin, data.variant(), "V1", List.of(new BomComponentInput(data.fabric(), 2_000)));
        receiveFabric(data, 150_000, "R1");
        var requirement = backend.requirements().calculate(admin, order.order(), Map.of(order.line(), bom.id()), data.warehouse()).getFirst();
        assertEquals(200_000, requirement.requiredQty());
        assertEquals(50_000, requirement.shortageQty());
    }

    @Test
    void productionCannotExceedOrderLine() {
        var order = confirmedOrder(100);
        var data = order.data();
        var bom = backend.boms().createVersion(admin, data.variant(), "V1", List.of(new BomComponentInput(data.fabric(), 1_500)));
        var today = LocalDate.now();
        fails(ErrorCode.BUSINESS_RULE, () -> backend.production().create(admin, "PR-1", order.line(), bom.id(), 101, today, today.plusDays(1)));
        fails(ErrorCode.INVALID_INPUT, () -> backend.production().create(admin, "PR-2", order.line(), bom.id(), 10, today, today.minusDays(1)));
    }

    @Test
    void startingProductionMovesOrderIntoProduction() {
        var started = startedProduction(50);
        assertEquals(ProductionStatus.MATERIAL_PREPARATION, backend.production().get(admin, started.production()).status());
        assertEquals(OrderStatus.IN_PRODUCTION, backend.orders().get(admin, started.order().order()).status());
        fails(ErrorCode.BUSINESS_RULE, () -> backend.production().start(admin, started.production()));
    }

    // ------------------------------------------------------------------ cutting

    @Test
    void cuttingConsumesAllocatedFabric() {
        var started = startedProduction(10);
        var cut = backend.cutting().create(admin, "CUT-1", started.production(), 10);
        var allocation = backend.cutting().allocate(admin, cut.id(), started.lot(), 16_000);
        var done = backend.cutting().complete(admin, key(), cut.id(), 10, List.of(new CuttingConsumptionInput(allocation.id(), 16_000, 1_000)));
        assertEquals(CuttingStatus.COMPLETED, done.status());
        assertEquals(10, done.completedQuantity());
        assertEquals(1_000, done.consumptions().getFirst().wasteQty());
        // 15 m + 50 m spare were received; 16 m consumed.
        assertEquals(49_000, backend.inventory().getLot(admin, started.lot()).physicalQuantity());
        assertEquals(ProductionStatus.SEWING, backend.production().get(admin, started.production()).status()); // cutting complete → sewing
    }

    @Test
    void cuttingIsGuarded() {
        var started = startedProduction(10);
        var cut = backend.cutting().create(admin, "CUT-1", started.production(), 10);
        fails(ErrorCode.BUSINESS_RULE, () -> backend.cutting().allocate(admin, cut.id(), started.lot(), 10_000_000));
        var allocation = backend.cutting().allocate(admin, cut.id(), started.lot(), 15_000);
        fails(ErrorCode.BUSINESS_RULE, () -> backend.cutting().complete(admin, key(), cut.id(), 11,
                List.of(new CuttingConsumptionInput(allocation.id(), 15_000, 0))));
        fails(ErrorCode.BUSINESS_RULE, () -> backend.cutting().complete(admin, key(), cut.id(), 10,
                List.of(new CuttingConsumptionInput(allocation.id(), 15_001, 0))));
        String posting = key();
        backend.cutting().complete(admin, posting, cut.id(), 10, List.of(new CuttingConsumptionInput(allocation.id(), 15_000, 0)));
        fails(ErrorCode.DUPLICATE_OPERATION, () -> backend.cutting().complete(admin, posting, cut.id(), 10,
                List.of(new CuttingConsumptionInput(allocation.id(), 15_000, 0))));
    }

    @Test
    void plannedCuttingCanBeCancelledAndReleasesFabric() {
        var started = startedProduction(10);
        var cut = backend.cutting().create(admin, "CUT-1", started.production(), 10);
        backend.cutting().allocate(admin, cut.id(), started.lot(), 15_000);
        assertEquals(15_000, backend.inventory().getLot(admin, started.lot()).reservedQuantity());
        assertEquals(CuttingStatus.CANCELLED, backend.cutting().cancel(admin, cut.id()).status());
        assertEquals(0, backend.inventory().getLot(admin, started.lot()).reservedQuantity());
    }

    // ------------------------------------------------------------------ sewing & quality

    @Test
    void sewingCannotReceiveMoreThanCut() {
        var started = startedProduction(10);
        var cut = backend.cutting().create(admin, "CUT-1", started.production(), 10);
        var allocation = backend.cutting().allocate(admin, cut.id(), started.lot(), 15_000);
        backend.cutting().complete(admin, key(), cut.id(), 10, List.of(new CuttingConsumptionInput(allocation.id(), 15_000, 0)));
        fails(ErrorCode.BUSINESS_RULE, () -> backend.sewing().receive(admin, "SEW-1", cut.id(), 11));
        var sew = backend.sewing().receive(admin, "SEW-1", cut.id(), 10);
        fails(ErrorCode.BUSINESS_RULE, () -> backend.sewing().recordProgress(admin, key(), sew.id(), 8, 3, "Broken seams"));
        fails(ErrorCode.INVALID_INPUT, () -> backend.sewing().recordProgress(admin, key(), sew.id(), 8, 2, null)); // rejection needs a reason
        var progressed = backend.sewing().recordProgress(admin, key(), sew.id(), 8, 2, "Broken seams");
        assertEquals(8, progressed.completedQuantity());
        assertEquals(2, progressed.rejectedQuantity());
    }

    @Test
    void qualityDecisionCreatesFinishedStock() {
        var sewn = sewnProduction(20);
        var data = sewn.started().order().data();
        var inspection = backend.quality().createInspection(admin, "QC-1", sewn.sewing(), data.warehouse(), 20);
        fails(ErrorCode.BUSINESS_RULE, () -> backend.quality().decide(admin, key(), inspection.id(), 18, 3, "Stains")); // 21 > 20 pending
        fails(ErrorCode.INVALID_INPUT, () -> backend.quality().decide(admin, key(), inspection.id(), 18, 2, null));   // rejection needs a reason
        backend.quality().decide(admin, key(), inspection.id(), 10, 0, null);   // decisions may be partial
        backend.quality().decide(admin, key(), inspection.id(), 8, 2, "Stains");
        var summary = backend.quality().summary(admin, sewn.started().production());
        assertEquals(18, summary.acceptedQuantity());
        assertEquals(2, summary.rejectedQuantity());
        var stock = backend.quality().finishedStock(admin, sewn.started().production());
        assertEquals(18, stock.getFirst().approvedQuantity());
        fails(ErrorCode.BUSINESS_RULE, () -> backend.quality().createInspection(admin, "QC-2", sewn.sewing(), data.warehouse(), 1));
    }

    // ------------------------------------------------------------------ costing

    @Test
    void costingRecordsEstimateAndActuals() {
        var sewn = sewnProduction(10);
        var data = sewn.started().order().data();
        long production = sewn.started().production();
        backend.costing().estimate(admin, key(), production, rate(data.fabric(), 200), 500);
        backend.costing().recordMaterialCosts(admin, key(), production, rate(data.fabric(), 200));
        backend.costing().recordOperationCost(admin, key(), production, "Sewing", 700);
        var summary = backend.costing().productionSummary(admin, production);
        assertTrue(summary.estimateRecorded());
        assertEquals(3_000, summary.estimatedMaterialMinor()); // 15 m × 2.00 TRY
        assertEquals(500, summary.estimatedOperationMinor());
        assertEquals(3_000, summary.actualMaterialMinor());
        assertEquals(700, summary.actualOperationMinor());
        assertEquals("TRY", summary.currency());
        fails(ErrorCode.DUPLICATE_OPERATION, () -> backend.costing().recordMaterialCosts(admin, key(), production, rate(data.fabric(), 200)));
    }

    // ------------------------------------------------------------------ shipment

    @Test
    void shipmentPostsApprovedStockAndFulfilsOrder() {
        var sewn = sewnProduction(10);
        var data = sewn.started().order().data();
        long order = sewn.started().order().order();
        var inspection = backend.quality().createInspection(admin, "QC-1", sewn.sewing(), data.warehouse(), 10);
        backend.quality().decide(admin, key(), inspection.id(), 10, 0, null);
        var shipment = backend.shipments().create(admin, "SH-1", order);
        var stock = backend.shipments().availableStock(admin, order).getFirst();
        fails(ErrorCode.BUSINESS_RULE, () -> backend.shipments().addItem(admin, shipment.id(), stock.id(), 11));
        backend.shipments().addItem(admin, shipment.id(), stock.id(), 10);
        var posted = backend.shipments().post(admin, key(), shipment.id());
        assertEquals(ShipmentStatus.POSTED, posted.status());
        assertEquals(OrderStatus.FULFILLED, backend.orders().get(admin, order).status());
        assertTrue(backend.shipments().availableStock(admin, order).isEmpty());
        fails(ErrorCode.BUSINESS_RULE, () -> backend.shipments().cancel(admin, shipment.id()));
    }

    @Test
    void shipmentNeedsAnOrderInProductionAndItems() {
        var started = startedProduction(5);
        var data = started.order().data();
        var idle = backend.orders().create(admin, "SO-2", data.customer());
        backend.orders().addLine(admin, idle.id(), data.variant(), 1);
        backend.orders().confirm(admin, idle.id());
        fails(ErrorCode.BUSINESS_RULE, () -> backend.shipments().create(admin, "SH-0", idle.id())); // not in production yet
        var shipment = backend.shipments().create(admin, "SH-1", started.order().order());
        fails(ErrorCode.BUSINESS_RULE, () -> backend.shipments().post(admin, key(), shipment.id()));
        assertEquals(ShipmentStatus.CANCELLED, backend.shipments().cancel(admin, shipment.id()).status());
    }
}
