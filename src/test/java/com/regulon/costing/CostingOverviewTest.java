package com.regulon.costing;

import com.regulon.common.domain.ErrorCode;
import com.regulon.costing.domain.CostRow;
import com.regulon.cutting.domain.CuttingConsumptionInput;
import com.regulon.inventory.domain.MaterialUnit;
import com.regulon.materials.domain.BomComponentInput;
import com.regulon.pricing.domain.PriceTier;
import com.regulon.pricing.domain.ProductPricing;
import com.regulon.routing.domain.Machine;
import com.regulon.routing.domain.RoutingStep;
import com.regulon.security.domain.Role;
import com.regulon.support.BackendTest;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CostingOverviewTest extends BackendTest {

    /**
     * 100 shirts sold at 150.00 TRY: 1.5 m fabric at 10.00 TRY/m and 10 standard minutes (4.50 TRY/min at 80 % =
     * 56.25 TRY labour). Plan: 1 500 + 5 625 = 7 125 TRY. Started, with 200 m fabric in one lot.
     */
    private record Scenario(MasterData data, long order, long production, long lot) { }

    private Scenario scenario() {
        var data = masterData();
        backend.pricing().savePricing(admin, new ProductPricing(data.product(), "TRY", 0, 0, null, List.of(new PriceTier(1, 15_000))));
        backend.routing().saveRouting(admin, data.product(), List.of(new RoutingStep(null, "Assemble", Machine.OVERLOCK, 10_000)));
        backend.pricing().setMaterialCost(admin, data.fabric(), 1_000);
        var bom = backend.boms().createVersion(admin, data.variant(), "V1", List.of(new BomComponentInput(data.fabric(), 1_500)));
        var order = backend.orders().create(admin, "SO-1", data.customer());
        var line = backend.orders().addLine(admin, order.id(), data.variant(), 100);
        backend.orders().confirm(admin, order.id());
        var production = backend.production().create(admin, "PR-1", line.id(), bom.id(), 100, LocalDate.now(), LocalDate.now().plusDays(5));
        backend.production().start(admin, production.id());
        long lot = backend.inventory().receipt(admin, key(), data.fabric(), data.warehouse(), "LOT", "R1", 200_000).id();
        return new Scenario(data, order.id(), production.id(), lot);
    }

    private void cut(Scenario x, String number, long pieces, long gross) {
        var batch = backend.cutting().create(admin, number, x.production(), pieces);
        var allocation = backend.cutting().allocate(admin, batch.id(), x.lot(), gross);
        backend.cutting().complete(admin, key(), batch.id(), pieces, List.of(new CuttingConsumptionInput(allocation.id(), gross, gross - pieces * 1_500)));
    }

    private long sew(String number, long cutting, long received) {
        return backend.sewing().receive(admin, number, cutting, received).id();
    }

    private CostRow row() { return backend.costing().overview(admin).rows().getFirst(); }

    @Test
    void standardPlanAndActualSoFarAreComparedForTheWorkDone() {
        var x = scenario();
        var before = row();
        assertEquals(150_000L, before.plannedMaterialMinor()); assertEquals(562_500, before.plannedLabourMinor());
        assertEquals(712_500L, before.plannedMinor()); assertFalse(before.estimateRecorded());
        assertEquals(0, before.actualMinor()); assertEquals(0L, before.plannedForProgressMinor()); assertNull(before.varianceBp());
        assertEquals(1_500_000L, before.revenueMinor()); assertEquals(5_250, before.plannedMarginBp());
        assertEquals(7_125L, before.plannedPerPieceMinor());

        cut(x, "CUT-1", 60, 96_000); // 96 m for 60 shirts: 6 m more than the recipe
        long cutting = backend.cutting().list(admin, x.production()).getFirst().id();
        long sewing = sew("SEW-1", cutting, 60);
        backend.sewing().recordProgress(admin, key(), sewing, 40, 0, null);
        var during = row();
        assertEquals(60, during.cut()); assertEquals(40, during.sewn());
        assertEquals(96_000, during.actualMaterialMinor()); assertFalse(during.materialPosted());
        assertEquals(225_000, during.actualLabourMinor()); assertFalse(during.labourPosted());
        // Plan for the work done: 60 × 15.00 material + 40 × 56.25 labour = 90 000 + 225 000.
        assertEquals(315_000L, during.plannedForProgressMinor());
        assertEquals(6_000L, during.varianceMinor()); assertEquals(190, during.varianceBp());
        assertEquals(321_000 + (712_500 - 315_000), during.projectedMinor());
        var overview = backend.costing().overview(admin);
        assertEquals(712_500, overview.plannedMinor()); assertEquals(321_000, overview.actualMinor()); assertEquals(190, overview.varianceBp());
        assertEquals(1, overview.orders().size()); assertEquals(1_500_000L, overview.orders().getFirst().revenueMinor());
    }

    @Test
    void bulkRecordingWritesPlannedAndFinalActualCostsOnce() {
        var x = scenario();
        var planned = backend.costing().recordPlannedCosts(admin);
        assertEquals(1, planned.recorded()); assertTrue(planned.skipped().isEmpty());
        var estimate = backend.costing().getEstimate(admin, x.production());
        assertEquals(150_000, estimate.materialTotalMinor()); assertEquals(562_500, estimate.operationTotalMinor());
        assertEquals(0, backend.costing().recordPlannedCosts(admin).recorded());
        assertTrue(row().estimateRecorded());

        cut(x, "CUT-1", 100, 160_000);
        long cutting = backend.cutting().list(admin, x.production()).getFirst().id();
        long sewing = sew("SEW-1", cutting, 100);
        assertEquals(1, backend.costing().overview(admin).readyToPost(), "material can be posted once cutting is complete");
        backend.sewing().recordProgress(admin, key(), sewing, 98, 2, "Broken seam");
        var posted = backend.costing().postActualCosts(admin);
        assertEquals(2, posted.recorded(), "material and labour");
        assertEquals(0, backend.costing().postActualCosts(admin).recorded());
        var done = row();
        assertTrue(done.materialPosted()); assertTrue(done.labourPosted());
        assertEquals(160_000, done.actualMaterialMinor()); assertEquals(562_500, done.actualLabourMinor());
        assertEquals(10_000L, done.varianceMinor()); assertEquals(140, done.varianceBp());
        assertFalse(done.readyForMaterial()); assertFalse(done.readyForLabour());
        assertEquals(722_500, backend.costing().orderSummary(admin, x.order()).actualTotalMinor(), "labour is an ordinary operation cost");
    }

    @Test
    void materialsWithoutCostAreReportedAndCustomerFabricCostsNothing() {
        var x = scenario();
        long button = backend.materials().create(admin, "BTN", "Button", MaterialUnit.PIECE).id();
        var variant = backend.products().createVariant(admin, x.data().product(), "P-1-L", "L", "BLUE");
        var bom = backend.boms().createVersion(admin, variant.id(), "V1", List.of(new BomComponentInput(x.data().fabric(), 1_600), new BomComponentInput(button, 4_000)));
        var other = backend.orders().create(admin, "SO-2", x.data().customer());
        var line = backend.orders().addLine(admin, other.id(), variant.id(), 10);
        backend.orders().confirm(admin, other.id());
        backend.production().create(admin, "PR-2", line.id(), bom.id(), 10, LocalDate.now(), LocalDate.now().plusDays(2));
        var run = backend.costing().recordPlannedCosts(admin);
        assertEquals(1, run.recorded()); assertEquals("No cost for BTN", run.skipped().get("PR-2"));
        var overview = backend.costing().overview(admin);
        assertEquals(1, overview.withoutPlan());
        assertNull(overview.rows().stream().filter(r -> r.productionNumber().equals("PR-2")).findFirst().orElseThrow().plannedMinor());

        // The customer keeps the fabric in their own warehouse: it is not costed.
        long store = backend.warehouses().create(admin, "CUST", "Customer fabric").id();
        backend.warehouses().setOwner(admin, store, x.data().customer());
        backend.inventory().receipt(admin, key(), x.data().fabric(), store, "C-LOT", "R1", 10_000);
        backend.pricing().setMaterialCost(admin, button, 25);
        var supplied = backend.costing().overview(admin).rows().stream().filter(r -> r.productionNumber().equals("PR-2")).findFirst().orElseThrow();
        assertEquals(1_000L, supplied.plannedMaterialMinor(), "10 × 4 buttons × 0.25 TRY; fabric free");
    }

    @Test
    void onlyCostingUsersRecord() {
        scenario();
        var viewer = user("viewer", Role.VIEWER);
        fails(ErrorCode.AUTHORIZATION, () -> backend.costing().recordPlannedCosts(viewer));
        fails(ErrorCode.AUTHORIZATION, () -> backend.costing().postActualCosts(viewer));
        assertEquals(1, backend.costing().overview(viewer).rows().size());
    }
}
