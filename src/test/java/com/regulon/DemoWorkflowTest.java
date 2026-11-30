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
}
