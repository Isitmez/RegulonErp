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
        // Estimate: (450 m + 300 m) × 1.00 TRY + 2 × 10.00 TRY operations. Actual: 780 m × 1.00 TRY + 2 × 12.00 TRY.
        assertEquals(77_000, result.estimatedTotalMinor());
        assertEquals(80_400, result.actualTotalMinor());

        var backend = Backend.initialize(config);
        var admin = backend.auth().authenticate(ErpDemo.ADMIN_USERNAME, "demo password 123".toCharArray());
        try {
            assertEquals(OrderStatus.PARTIALLY_FULFILLED, backend.orders().get(admin, result.orderId()).status());
            var overview = backend.reports().productionOverview(admin, result.productionIds().getFirst());
            assertEquals(300, overview.plannedQuantity());
            assertEquals(300, overview.cutCompleted());
            assertEquals(300, overview.sewingCompleted());
            assertEquals(290, overview.qualityAccepted());
            assertEquals(290, overview.shippedQuantity());
            assertFalse(backend.history().list(admin, null, null, 50, 0).isEmpty(), "workflow should leave an activity trail");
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
            assertEquals(39, shipping.ready().getFirst().unassigned(), "99 approved Nordwear tees, 60 on a draft shipment");
            assertTrue(shipping.shipments().stream().anyMatch(s -> s.stage().equals("DRAFT") && s.cartons() == 2));
            assertTrue(shipping.shipments().stream().anyMatch(s -> s.stage().equals("DELIVERED") && s.packing() != null));
        } finally { backend.auth().logout(admin); }
    }
}
