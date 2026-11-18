package com.regulon.workflow;

import com.regulon.Backend;
import com.regulon.common.domain.RegulonException;
import com.regulon.common.infrastructure.database.DatabaseConfig;
import com.regulon.demo.ErpDemo;
import com.regulon.inventory.domain.MaterialUnit;
import com.regulon.orders.domain.OrderStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class ErpEndToEndWorkflowTest {

    @TempDir
    Path tempDir;

    @Test
    void erpDemoPopulatesCoreAndExtendedModulesAndPreservesAllInvariants() {
        Path demoFile = tempDir.resolve("demo-workflow.db");
        var config = new DatabaseConfig(demoFile, 5_000);
        char[] password = "DemoAdminPassword123!".toCharArray();

        var result = ErpDemo.run(config, password);
        assertEquals(750_000L, result.requiredMaterialQuantity());
        assertEquals(480L, result.acceptedQuantity());
        assertEquals(20L, result.rejectedQuantity());
        assertEquals(480L, result.shippedQuantity());
        assertEquals(20L, result.unfulfilledQuantity());
        assertEquals(30_000L, result.wasteQuantity());

        var backend = Backend.initialize(config);
        var session = backend.auth().authenticate(ErpDemo.ADMIN_USERNAME, password);

        // Verify V006-V008 extended demo data (Item 3.1)
        assertFalse(backend.collections().listCollections(session, 50, 0).isEmpty());
        assertFalse(backend.collections().listModels(session, 50, 0).isEmpty());
        assertEquals(2, backend.transfers().list(session, 50, 0).size());
        assertEquals(1, backend.returns().list(session, 50, 0).size());
        assertEquals(1, backend.returns().releases(session, 50, 0).size());
        assertEquals(1, backend.returns().replacements(session, 50, 0).size());
        assertEquals(1, backend.subcontract().list(session, 50, 0).size());
        assertTrue(backend.fulfillment().schedule(session, result.orderId()).isPresent());
        assertTrue(backend.fulfillment().delivery(session, result.shipmentId()).orElseThrow().delivered());

        // Verify hybrid #ID · username in Order Timeline and Activity History (Items 1.3 & 3.4)
        var timeline = backend.fulfillment().timeline(session, result.orderId(), 100, 0);
        assertFalse(timeline.isEmpty());
        assertTrue(timeline.getFirst().actorDisplay().contains("· " + ErpDemo.ADMIN_USERNAME));

        var subcontractEvents = backend.history().list(session, "DEMO-SUB-01", "Subcontracting", 50, 0);
        assertTrue(subcontractEvents.stream().anyMatch(e -> "CREATED".equals(e.action()) && e.actorName().contains("· " + ErpDemo.ADMIN_USERNAME)));
    }

    @Test
    void masterDataUpdatesVariantUpdatesDraftLineOperationsAndLowStockReservationsWork() {
        var config = new DatabaseConfig(tempDir.resolve("crud-workflow.db"), 5_000);
        var backend = Backend.initialize(config);
        char[] password = "AdminPassword123!".toCharArray();
        backend.auth().bootstrapAdmin("admin", password);
        var s = backend.auth().authenticate("admin", password);

        // Master Data create & update (Item 2.1)
        var c1 = backend.customers().create(s, "CUST-A", "Customer Alpha", "a@example.com", "111");
        var c1Updated = backend.customers().update(s, c1.id(), "CUST-A", "Customer Alpha Updated", "alpha@example.com", "222");
        assertEquals("Customer Alpha Updated", c1Updated.name());

        var sup = backend.suppliers().create(s, "SUP-A", "Supplier Alpha", null, null);
        var supUpdated = backend.suppliers().update(s, sup.id(), "SUP-A", "Supplier Alpha Updated", "sup@example.com", "333");
        assertEquals("sup@example.com", supUpdated.email());

        var wh = backend.warehouses().create(s, "WH-01", "Main Warehouse");
        var whUpdated = backend.warehouses().update(s, wh.id(), "WH-01", "Central Warehouse");
        assertEquals("Central Warehouse", whUpdated.name());

        var mat = backend.materials().create(s, "MAT-01", "Cotton Yarn", MaterialUnit.KILOGRAM);
        var matUpdated = backend.materials().update(s, mat.id(), "MAT-01", "Organic Cotton Yarn", MaterialUnit.KILOGRAM);
        assertEquals("Organic Cotton Yarn", matUpdated.name());

        // Product & Variant update (Item 3.2)
        var prod = backend.products().create(s, "PRD-01", "Classic Polo");
        var variant = backend.products().createVariant(s, prod.id(), "PRD-01-S-BLK", "S", "BLACK");
        var variantUpdated = backend.products().updateVariant(s, variant.id(), "PRD-01-M-NVY", "M", "NAVY");
        assertEquals("PRD-01-M-NVY", variantUpdated.sku());
        assertEquals("M", variantUpdated.size());
        assertEquals("NAVY", variantUpdated.color());

        // Customer order draft line update/remove & customer filter search (Item 2.2)
        var order = backend.orders().create(s, "SO-100", c1.id());
        var orderLine = backend.orders().addLine(s, order.id(), variant.id(), 50);
        assertEquals(75, backend.orders().updateLine(s, orderLine.id(), 75).quantity());
        backend.orders().removeLine(s, orderLine.id());
        assertTrue(backend.orders().lines(s, order.id()).isEmpty());

        assertEquals(1, backend.orders().search(s, null, c1.id(), OrderStatus.DRAFT, 50, 0).size());
        assertTrue(backend.orders().search(s, null, 9999L, null, 50, 0).isEmpty());

        // Purchase order draft line update/remove (Item 2.2)
        var po = backend.purchasing().create(s, "PO-100", sup.id());
        var poLine = backend.purchasing().addLine(s, po.id(), mat.id(), 10_000);
        assertEquals(20_000, backend.purchasing().updateLine(s, po.id(), poLine.id(), 20_000).quantity());
        backend.purchasing().removeLine(s, po.id(), poLine.id());
        assertTrue(backend.purchasing().get(s, po.id()).lines().isEmpty());

        // Inventory receipt, lowStock check, reserve, release, consumeReserved (Item 2.4)
        var lot = backend.inventory().receipt(s, "REC-01", mat.id(), wh.id(), "LOT-1", "ROLL-1", 10_000);
        // Material unit cannot be changed once stock lot exists
        assertThrows(RegulonException.class,
                () -> backend.materials().update(s, mat.id(), "MAT-01", "Organic Cotton Yarn", MaterialUnit.METER));

        assertEquals(1, backend.inventory().lowStock(s, wh.id(), 10_000, 50, 0).size());
        assertTrue(backend.inventory().lowStock(s, wh.id(), 5_000, 50, 0).isEmpty());

        var reservation = backend.inventory().reserve(s, "RES-01", "MANUAL-HOLD", lot.id(), 6_000);
        assertEquals(4_000, backend.inventory().getLot(s, lot.id()).availableQuantity());
        assertEquals(1, backend.inventory().lowStock(s, wh.id(), 5_000, 50, 0).size());

        var afterRelease = backend.inventory().release(s, "REL-01", reservation.id(), 2_000);
        assertEquals(4_000, afterRelease.remainingQuantity());
        assertEquals("ACTIVE", afterRelease.status());

        var afterConsume = backend.inventory().consumeReserved(s, "CON-RES-01", reservation.id(), 4_000);
        assertEquals(0, afterConsume.remainingQuantity());
        assertEquals("CONSUMED", afterConsume.status());
        assertEquals(6_000, backend.inventory().getLot(s, lot.id()).physicalQuantity());
    }
}
