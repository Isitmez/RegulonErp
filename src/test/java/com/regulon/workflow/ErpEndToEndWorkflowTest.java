package com.regulon.workflow;

import com.regulon.Backend;
import com.regulon.common.domain.RegulonException;
import com.regulon.common.infrastructure.database.DatabaseConfig;
import com.regulon.demo.ErpDemo;
import com.regulon.inventory.domain.MaterialUnit;
import com.regulon.materials.domain.BomComponentInput;
import com.regulon.orders.domain.OrderStatus;
import com.regulon.purchasing.domain.PurchaseStatus;
import com.regulon.purchasing.domain.ReceiptLineInput;
import com.regulon.settings.domain.DocumentType;
import com.regulon.settings.domain.SystemSettingsInput;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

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

    @Test
    void mrpShortageToPurchaseOrderMultiSupplierSplitNetShortageAndTraceabilityWork() {
        var config = new DatabaseConfig(tempDir.resolve("mrp-purchasing.db"), 5_000);
        var backend = Backend.initialize(config);
        char[] password = "AdminPassword123!".toCharArray();
        backend.auth().bootstrapAdmin("admin", password);
        var s = backend.auth().authenticate("admin", password);

        var customer = backend.customers().create(s, "CUST-MRP", "Meridyen Giyim", null, null);
        var fabricSupplier = backend.suppliers().create(s, "SUP-FAB", "Kumas Tekstil A.S.", null, null);
        var trimSupplier = backend.suppliers().create(s, "SUP-TRM", "Aksesuar Dugme Ltd.", null, null);
        var warehouse = backend.warehouses().create(s, "WH-MRP", "Ana Depo");

        var fabric = backend.materials().create(s, "MAT-FAB", "Denim Fabric", MaterialUnit.METER);
        var button = backend.materials().create(s, "MAT-BTN", "Metal Button", MaterialUnit.PIECE);

        var product = backend.products().create(s, "JKT-01", "Denim Jacket");
        var variant = backend.products().createVariant(s, product.id(), "JKT-01-L-IND", "L", "INDIGO");

        // 1 jacket requires 2.000 m fabric and 6 pieces (6_000 scaled) of buttons
        var bom = backend.boms().createVersion(s, variant.id(), "V1", List.of(
                new BomComponentInput(fabric.id(), 2_000),
                new BomComponentInput(button.id(), 6_000)));

        // Order 100 jackets -> requires 200.000 m fabric and 600 pcs buttons
        var order = backend.orders().create(s, "SO-MRP-100", customer.id());
        var line = backend.orders().addLine(s, order.id(), variant.id(), 100);
        backend.orders().confirm(s, order.id());

        // Put 50.000 m fabric in stock -> fabric shortage = 150.000 m, button shortage = 600_000 (600 pcs)
        backend.inventory().receipt(s, "INIT-FAB-REC", fabric.id(), warehouse.id(), "LOT-F1", "R-1", 50_000);

        var selectedBoms = Map.of(line.id(), bom.id());
        var requirements = backend.requirements().calculate(s, order.id(), selectedBoms, warehouse.id());
        assertEquals(2, requirements.size());

        // Step 1: Split shortages by creating PO-1 only for Fabric with fabricSupplier
        var poFabric = backend.requirements().createPurchaseOrder(
                s, order.id(), selectedBoms, warehouse.id(),
                "PO-SO-MRP-100-1", fabricSupplier.id(),
                Map.of(fabric.id(), 150_000L));
        assertEquals(PurchaseStatus.DRAFT, poFabric.status());
        assertEquals(1, poFabric.lines().size());
        assertEquals(fabric.id(), poFabric.lines().getFirst().materialId());
        assertEquals(150_000L, poFabric.lines().getFirst().quantity());

        // Verify traceability link for PO-1
        var link1 = backend.purchasing().getMrpLink(s, poFabric.id()).orElseThrow();
        assertEquals(order.id(), link1.customerOrderId());
        assertEquals("SO-MRP-100", link1.customerOrderNumber());
        assertEquals(warehouse.id(), link1.warehouseId());
        assertEquals("Ana Depo", link1.warehouseName());

        // Open purchase quantities should now report 150_000 for fabric and 0 for button
        var openAfterPo1 = backend.requirements().openPurchaseQuantities(s, order.id());
        assertEquals(150_000L, openAfterPo1.getOrDefault(fabric.id(), 0L));
        assertEquals(0L, openAfterPo1.getOrDefault(button.id(), 0L));

        // Step 2: Automatic net-shortage PO generation for trimSupplier should order ONLY the remaining button shortage (600_000)
        var poButtons = backend.requirements().createPurchaseOrder(
                s, order.id(), selectedBoms, warehouse.id(),
                "PO-SO-MRP-100-2", trimSupplier.id());
        assertEquals(1, poButtons.lines().size());
        assertEquals(button.id(), poButtons.lines().getFirst().materialId());
        assertEquals(600_000L, poButtons.lines().getFirst().quantity());

        // Step 3: Attempting another automatic net-shortage PO when all shortages are covered by active POs must fail
        assertThrows(RegulonException.class, () -> backend.requirements().createPurchaseOrder(
                s, order.id(), selectedBoms, warehouse.id(),
                "PO-SO-MRP-100-3", trimSupplier.id()));

        // Verify both POs are listed for the customer order
        assertEquals(2, backend.purchasing().listByCustomerOrder(s, order.id()).size());
        assertTrue(backend.purchasing().listMrpLinks(s).containsKey(poFabric.id()));
        assertTrue(backend.purchasing().listMrpLinks(s).containsKey(poButtons.id()));

        // Place and partially/fully receive PO-1, verify net coverage & timeline audit events
        backend.purchasing().placeOrder(s, poFabric.id());
        backend.purchasing().receive(s, poFabric.id(), "REC-MRP-FAB-1", warehouse.id(),
                List.of(new ReceiptLineInput(poFabric.lines().getFirst().id(), "LOT-F2", "R-2", 150_000L)));

        // Cancel PO-2 (buttons) and verify that net shortage becomes uncovered again so a replacement PO can be generated
        backend.purchasing().cancel(s, poButtons.id());
        var poButtonsReplacement = backend.requirements().createPurchaseOrder(
                s, order.id(), selectedBoms, warehouse.id(),
                "PO-SO-MRP-100-2R", trimSupplier.id());
        assertEquals(1, poButtonsReplacement.lines().size());
        assertEquals(600_000L, poButtonsReplacement.lines().getFirst().quantity());

        // Customer order timeline should contain MRP_PO_CREATED, MRP_PO_ORDERED, MRP_PO_RECEIVED, MRP_PO_CANCELLED
        var timeline = backend.fulfillment().timeline(s, order.id(), 100, 0);
        assertTrue(timeline.stream().anyMatch(e -> "MRP_PO_CREATED".equals(e.event())));
        assertTrue(timeline.stream().anyMatch(e -> "MRP_PO_ORDERED".equals(e.event())));
        assertTrue(timeline.stream().anyMatch(e -> "MRP_PO_RECEIVED".equals(e.event())));
        assertTrue(timeline.stream().anyMatch(e -> "MRP_PO_CANCELLED".equals(e.event())));
    }

    @Test
    void systemSettingsUpdateAndDocumentNumberSuggestionsWork() {
        var config = new DatabaseConfig(tempDir.resolve("system-settings.db"), 5_000);
        var backend = Backend.initialize(config);
        char[] password = "AdminPassword123!".toCharArray();
        backend.auth().bootstrapAdmin("admin", password);
        var s = backend.auth().authenticate("admin", password);

        // Verify initial default settings (Item 5.5)
        var initial = backend.settings().get(s);
        assertEquals("REGULON Textile Manufacturing", initial.companyName());
        assertEquals("TRY", initial.currencyCode());
        assertEquals(MaterialUnit.METER, initial.defaultMaterialUnit());
        assertEquals(10_000L, initial.defaultLowStockThreshold());
        assertEquals(7, initial.defaultProductionLeadDays());
        assertEquals("SO-", initial.orderPrefix());
        assertEquals("PO-", initial.purchasePrefix());
        assertEquals("PROD-", initial.productionPrefix());

        // Next number suggestion before and after creating an order
        assertEquals("SO-001", backend.settings().suggestNextNumber(s, DocumentType.CUSTOMER_ORDER));
        var customer = backend.customers().create(s, "CUST-SET", "Settings Customer", null, null);
        backend.orders().create(s, "SO-001", customer.id());
        assertEquals("SO-002", backend.settings().suggestNextNumber(s, DocumentType.CUSTOMER_ORDER));

        // Update settings with custom company profile, defaults, and document prefixes
        var updated = backend.settings().update(s, new SystemSettingsInput(
                "Anadolu Tekstil San. ve Tic. A.S.",
                "Merter Tekstil Merkezi, Istanbul · +90 212 555 00 00",
                "URETIM VE OPERASYON RAPORU",
                MaterialUnit.KILOGRAM,
                25_000L,
                14,
                "ORD-", "PUR-", "PRD-", "KES-", "DIK-",
                "KAL-", "SVK-", "TRN-", "IAD-", "FSN-"));
        assertEquals("Anadolu Tekstil San. ve Tic. A.S.", updated.companyName());
        assertEquals("Merter Tekstil Merkezi, Istanbul · +90 212 555 00 00", updated.companyContact());
        assertEquals("URETIM VE OPERASYON RAPORU", updated.reportHeader());
        assertEquals(MaterialUnit.KILOGRAM, updated.defaultMaterialUnit());
        assertEquals(25_000L, updated.defaultLowStockThreshold());
        assertEquals(14, updated.defaultProductionLeadDays());
        assertEquals("ORD-", updated.orderPrefix());
        assertEquals("PUR-", updated.purchasePrefix());
        assertEquals("PRD-", updated.productionPrefix());

        var nextMap = backend.settings().suggestAllNextNumbers(s);
        assertEquals("ORD-002", nextMap.get(DocumentType.CUSTOMER_ORDER));
        assertEquals("PUR-001", nextMap.get(DocumentType.PURCHASE_ORDER));
        assertEquals("PRD-001", nextMap.get(DocumentType.PRODUCTION_ORDER));
        assertEquals("FSN-001", nextMap.get(DocumentType.SUBCONTRACT_JOB));

        // Activity History should contain Settings UPDATED entry
        var events = backend.history().list(s, "Anadolu Tekstil", "Settings", 50, 0);
        assertTrue(events.stream().anyMatch(e -> "UPDATED".equals(e.action())));
    }
}
