package com.regulon;

import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.common.infrastructure.database.DatabaseConfig;
import com.regulon.demo.ErpDemo;
import com.regulon.orders.domain.OrderStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * End-to-end characterization of the complete textile workflow (order → BOM → purchasing → production → cutting →
 * sewing → quality → costing → shipment), driven by {@link ErpDemo} through the public services. The expected
 * numbers are derived from the demo inputs, so any behavioural change in quantities, costs or stock shows up here.
 */
class DemoWorkflowTest {
    @TempDir Path folder;

    @Test
    void demoProducesConsistentTotals() {
        var config = new DatabaseConfig(folder.resolve("demo.db"), 5000);
        var result = ErpDemo.run(config, "demo password 123".toCharArray());

        // 500 shirts × 1.5 m fabric; no stock existed when requirements were calculated.
        assertEquals(750_000, result.requiredMaterialQuantity());
        assertEquals(750_000, result.initialShortageQuantity());
        // Quality: 290 + 190 accepted, 10 + 10 rejected; everything accepted was shipped.
        assertEquals(480, result.acceptedQuantity());
        assertEquals(20, result.rejectedQuantity());
        assertEquals(480, result.shippedQuantity());
        assertEquals(20, result.unfulfilledQuantity());
        // 780 m received and 780 m consumed (gross, including 30 m waste); nothing left reserved.
        assertEquals(0, result.physicalMaterialQuantity());
        assertEquals(0, result.reservedMaterialQuantity());
        assertEquals(30_000, result.wasteQuantity());
        var backend = Backend.initialize(config);
        var admin = backend.auth().authenticate(ErpDemo.ADMIN_USERNAME, "demo password 123".toCharArray());
        try {
            // Estimate: (450 m + 300 m) × 72.00 TRY + labour for 500 shirts from the standard T-shirt minutes.
            // Actual: 780 m × 72.00 TRY + the same labour (posted when sewing finished) + 300.00 TRY enzyme wash.
            var tee = backend.products().list(admin).stream().filter(p -> p.code().equals("DEMO-TEE")).findFirst().orElseThrow();
            long labour = backend.pricing().costSettings(admin).labourMinor(backend.routing().totalSam(admin).get(tee.id()));
            assertTrue(labour > 0);
            assertEquals(5_400_000 + 500 * labour, result.estimatedTotalMinor());
            assertEquals(5_616_000 + 500 * labour + 30_000, result.actualTotalMinor());
            assertEquals(OrderStatus.PARTIALLY_FULFILLED, backend.orders().get(admin, result.orderId()).status());
            var overview = backend.reports().productionOverview(admin, result.productionIds().getFirst());
            assertEquals(300, overview.plannedQuantity());
            assertEquals(300, overview.cutCompleted());
            assertEquals(300, overview.sewingCompleted());
            assertEquals(290, overview.qualityAccepted());
            assertEquals(290, overview.shippedQuantity());
            assertFalse(backend.history().list(admin, null, null, 50, 0).isEmpty(), "workflow should leave an activity trail");

            // Side processes are seeded so every screen has something to show.
            var transfers = backend.transfers().views(admin);
            assertEquals(java.util.Set.of(com.regulon.transfers.domain.TransferStatus.values()),
                    transfers.stream().map(t -> t.transfer().status()).collect(java.util.stream.Collectors.toSet()), "draft, on the road and received transfers");
            var jobs = backend.subcontract().views(admin);
            assertEquals(2, jobs.size());
            assertTrue(jobs.stream().anyMatch(j -> j.job().status() == com.regulon.subcontract.domain.SubcontractStatus.SENT && j.job().acceptedQuantity() == 8));
            var stages = backend.returns().views(admin).stream().map(com.regulon.returns.domain.ReturnView::stage).collect(java.util.stream.Collectors.toSet());
            assertEquals(java.util.EnumSet.of(com.regulon.returns.domain.ReturnView.Stage.RECEIVED, com.regulon.returns.domain.ReturnView.Stage.REWORK,
                    com.regulon.returns.domain.ReturnView.Stage.REPLACING, com.regulon.returns.domain.ReturnView.Stage.SCRAPPED), stages);
            assertEquals(4, backend.collections().modelViews(admin).size());
            assertTrue(backend.shipments().overview(admin).shipments().stream().anyMatch(s -> s.stage().equals("IN_TRANSIT")), "a shipment on the road");
            var register = backend.orders().register(admin);
            assertEquals(480, register.stream().filter(r -> r.order().orderNumber().equals("DEMO-SO-500")).findFirst().orElseThrow().shipped());
            assertTrue(register.stream().anyMatch(r -> r.valueBaseMinor() != null && r.valueBaseMinor() > 0), "priced orders carry a value");
        } finally { backend.auth().logout(admin); }
    }

    @Test
    void demoSeedsTheShopFloor() {
        var config = new DatabaseConfig(folder.resolve("shopfloor.db"), 5000);
        ErpDemo.run(config, "demo password 123".toCharArray());
        var backend = Backend.initialize(config);
        var admin = backend.auth().authenticate(ErpDemo.ADMIN_USERNAME, "demo password 123".toCharArray());
        try {
            var cutting = backend.lays().overview(admin);
            assertEquals(3, cutting.lays().size());
            assertEquals(java.util.Set.of(com.regulon.cutting.domain.LayStatus.COMPLETED, com.regulon.cutting.domain.LayStatus.PLANNED),
                    cutting.lays().stream().map(l -> l.status()).collect(java.util.stream.Collectors.toSet()));
            assertEquals(1, cutting.openLays());
            var sewing = backend.sewing().board(admin, java.time.LocalDate.now());
            assertEquals(2, sewing.lines().size());
            assertTrue(sewing.week().stream().filter(d -> d.completed() > 0).count() >= 4, "four days of output");
            var counts = backend.stockControl().counts(admin);
            assertEquals(com.regulon.inventory.domain.StockCount.Status.POSTED, counts.getFirst().status());
            assertEquals(2, counts.getFirst().differences());
            var stock = backend.stockControl().overview(admin);
            assertTrue(stock.belowMinimum() >= 1);
            var costs = backend.costing().overview(admin);
            assertTrue(costs.rows().stream().filter(r -> r.estimateRecorded()).count() >= 4);
            assertTrue(costs.rows().stream().anyMatch(r -> r.labourPosted()));
            var bundled = backend.bundles().batches(admin).stream().filter(b -> b.bundles() > 0).toList();
            assertEquals(1, bundled.size(), "one bundled batch");
            assertEquals(1, bundled.getFirst().completedBundles(), "its first bundle finished today");
            assertTrue(backend.bundles().operators(admin).size() >= 4);
            assertFalse(backend.bundles().scans(admin, java.time.LocalDate.now()).isEmpty());
            assertTrue(backend.bundles().payroll(admin, java.time.LocalDate.now(), java.time.LocalDate.now()).payMinor() > 0);
        } finally { backend.auth().logout(admin); }
    }

    @Test
    void demoRefusesAnExistingDatabase() throws Exception {
        var file = folder.resolve("existing.db");
        Files.createFile(file);
        var failure = assertThrows(RegulonException.class, () -> ErpDemo.run(new DatabaseConfig(file, 5000), "demo password 123".toCharArray()));
        assertEquals(ErrorCode.INVALID_INPUT, failure.code());
    }

    @Test
    void demoCreatesTextileCatalog() {
        var config = new DatabaseConfig(folder.resolve("textile.db"), 5000);
        var result = ErpDemo.run(config, "demo password 123".toCharArray());
        var backend = Backend.initialize(config);
        var admin = backend.auth().authenticate(ErpDemo.ADMIN_USERNAME, "demo password 123".toCharArray());
        try {
            assertTrue(backend.referenceData().colors(admin).size() >= 4);
            assertTrue(backend.referenceData().sizeSets(admin).size() >= 2);
            var fabric = backend.materials().spec(admin, result.materialId()).orElseThrow();
            assertEquals(com.regulon.inventory.domain.MaterialCategory.FABRIC, fabric.category());
            assertEquals(100, fabric.composition().values().stream().mapToInt(Integer::intValue).sum());
            var tee = backend.products().list(admin).stream().filter(p -> p.code().equals("DEMO-TEE")).findFirst().orElseThrow();
            var spec = backend.products().spec(admin, tee.id()).orElseThrow();
            assertEquals(result.materialId(), spec.mainFabricId());
            assertFalse(backend.products().measurements(admin, tee.id()).isEmpty());
            assertTrue(backend.products().specs(admin).size() >= 3, "tee, polo and sweatshirt should have technical cards");
        } finally { backend.auth().logout(admin); }
    }

    @Test
    void demoCreatesCommercialData() {
        var config = new DatabaseConfig(folder.resolve("commercial.db"), 5000);
        ErpDemo.run(config, "demo password 123".toCharArray());
        var backend = Backend.initialize(config);
        var admin = backend.auth().authenticate(ErpDemo.ADMIN_USERNAME, "demo password 123".toCharArray());
        try {
            assertEquals(4, backend.currencies().todaysRates(admin).size());
            assertEquals(3, backend.pricing().pricings(admin).size());
            assertTrue(backend.pricing().materialCosts(admin).size() >= 9, "fabrics and trims should be costed");
            for (var productId : backend.pricing().pricings(admin).keySet()) {
                var sheet = backend.pricing().sheet(admin, productId);
                assertTrue(sheet.variants().stream().allMatch(com.regulon.pricing.domain.VariantCost::complete), "every demo variant has a cost");
                assertTrue(sheet.tiers().getFirst().minMarginBp() > 0, "demo price lists should be profitable");
            }
            assertEquals(1, backend.warehouses().owners(admin).size());
            var orders = backend.orders().search(admin, "DEMO-SO-", null, null, 10, 0);
            var nord = orders.stream().filter(o -> o.orderNumber().equals("DEMO-SO-NORD-01")).findFirst().orElseThrow();
            var profit = backend.pricing().orderProfit(admin, nord.id());
            assertTrue(profit.locked() && profit.complete());
            assertEquals(560L, profit.lines().getFirst().unitPriceMinor(), "600 tees hit the 500+ tier");
            var polo = orders.stream().filter(o -> o.orderNumber().equals("DEMO-SO-POLO-02")).findFirst().orElseThrow();
            assertEquals(650L, backend.pricing().orderProfit(admin, polo.id()).lines().getFirst().unitPriceMinor(), "360 polos hit the 300+ tier");
            assertEquals(3, backend.routing().totalSam(admin).size(), "tee, polo and sweatshirt have sewing operations");
            var today = java.time.LocalDate.now();
            var summary = backend.pricing().commercialSummary(admin, today.withDayOfMonth(1), today);
            assertTrue(summary.revenueBaseMinor() > 0 && summary.marginBp() > 0 && summary.draftValueBaseMinor() > 0);
            assertTrue(summary.topProducts().size() >= 2, "tees and sweatshirts were sold");
            var board = backend.production().board(admin);
            assertTrue(board.size() >= 12, "two demo productions plus the planned Nordwear and sweatshirt orders");
            assertTrue(board.stream().anyMatch(b -> b.production().status() == com.regulon.production.domain.ProductionStatus.PLANNED));
            assertTrue(board.stream().anyMatch(b -> b.dueDate() != null));
            var quality = backend.quality().stats(admin, today.minusDays(1), today);
            assertTrue(quality.pareto().size() >= 8, "demo inspections log defects of several types");
            assertEquals(1, quality.auditsFailed()); assertEquals(2, quality.auditsPassed());
            var work = backend.quality().work(admin);
            assertTrue(work.open().isEmpty(), "the audited Nordwear pieces were decided");
            assertEquals(48, work.toInspect().getFirst().pieces());
            var purchasing = backend.purchasing().overview(admin);
            assertFalse(purchasing.suggestions().isEmpty(), "planned sweatshirts need more fabric than stock and open orders");
            assertTrue(purchasing.orders().stream().anyMatch(o -> o.late(today)), "the EUR trims order is overdue");
            var shipping = backend.shipments().overview(admin);
            assertEquals(19, shipping.ready().getFirst().unassigned(), "99 approved Nordwear tees: 60 on a draft shipment, 20 on the road");
            assertTrue(shipping.shipments().stream().anyMatch(s -> s.stage().equals("DRAFT") && s.cartons() == 2));
            assertTrue(shipping.shipments().stream().anyMatch(s -> s.stage().equals("DELIVERED") && s.packing() != null));
        } finally { backend.auth().logout(admin); }
    }
}
