package com.regulon;

import com.regulon.support.TestDatabase;
import com.regulon.common.domain.ErrorCode;
import com.regulon.common.infrastructure.database.DatabaseConfig;
import com.regulon.cutting.domain.CuttingConsumptionInput;
import com.regulon.production.domain.ProductionStatus;
import com.regulon.returns.domain.ReturnStatus;
import com.regulon.subcontract.domain.SubcontractStatus;
import com.regulon.support.BackendTest;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Returns & rework, subcontracting, delivery tracking, collections, activity history, reports, backups and
 * schema migrations.
 */
class ExtendedModulesTest extends BackendTest {

    /** A fully shipped order of {@code quantity} units; returns the posted shipment's id and its first item. */
    private record Shipped(SewnProduction sewn, long shipment, long item) { }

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
        return new Shipped(sewn, shipment.id(), item.id());
    }

    // ------------------------------------------------------------------ returns & rework

    @Test
    void returnGoesThroughReworkReleaseAndReplacement() {
        var shipped = shipped(10);
        var data = shipped.sewn().started().order().data();
        fails(ErrorCode.BUSINESS_RULE, () -> backend.returns().create(admin, "RT-0", shipped.item(), 11, "Too many"));
        var record = backend.returns().create(admin, "RT-1", shipped.item(), 4, "Wrong size");
        assertEquals(ReturnStatus.RECEIVED, record.status());
        fails(ErrorCode.BUSINESS_RULE, () -> backend.returns().resolve(admin, record.id(), false, "Skipping rework"));
        backend.returns().startRework(admin, record.id(), "Resewing");
        assertEquals(ReturnStatus.RESOLVED, backend.returns().resolve(admin, record.id(), false, "Fixed").status());
        fails(ErrorCode.BUSINESS_RULE, () -> backend.returns().release(admin, record.id(), data.warehouse(), 2, 1, "Partial count"));
        var release = backend.returns().release(admin, record.id(), data.warehouse(), 3, 1, "Inspected");
        fails(ErrorCode.DUPLICATE_OPERATION, () -> backend.returns().release(admin, record.id(), data.warehouse(), 3, 1, "Again"));
        fails(ErrorCode.BUSINESS_RULE, () -> backend.returns().dispatchReplacement(admin, release.id(), "RP-0", 4, "Buyer", "Istanbul"));
        var dispatch = backend.returns().dispatchReplacement(admin, release.id(), "RP-1", 3, "Buyer", "Istanbul");
        backend.returns().markReplacementDelivered(admin, dispatch.id());
        fails(ErrorCode.DUPLICATE_OPERATION, () -> backend.returns().markReplacementDelivered(admin, dispatch.id()));
        assertEquals(1, backend.returns().replacements(admin, 10, 0).size());
    }

    @Test
    void returnCanBeScrappedDirectly() {
        var shipped = shipped(5);
        var record = backend.returns().create(admin, "RT-1", shipped.item(), 1, "Torn");
        assertEquals(ReturnStatus.SCRAPPED, backend.returns().resolve(admin, record.id(), true, "Not repairable").status());
    }

    // ------------------------------------------------------------------ subcontracting

    @Test
    void subcontractJobCompletesSewingAndPostsCostOnce() {
        var started = startedProduction(10);
        var data = started.order().data();
        var cut = backend.cutting().create(admin, "CUT-1", started.production(), 10);
        var allocation = backend.cutting().allocate(admin, cut.id(), started.lot(), 15_000);
        backend.cutting().complete(admin, key(), cut.id(), 10, List.of(new CuttingConsumptionInput(allocation.id(), 15_000, 0)));
        var sew = backend.sewing().receive(admin, "SEW-1", cut.id(), 10);

        var due = LocalDate.now().plusDays(3);
        fails(ErrorCode.BUSINESS_RULE, () -> backend.subcontract().create(admin, "JOB-0", started.production(), data.supplier(), 11, due, 5_000));
        var job = backend.subcontract().create(admin, "JOB-1", started.production(), data.supplier(), 10, due, 5_000);
        fails(ErrorCode.BUSINESS_RULE, () -> backend.subcontract().receive(admin, key(), job.id(), 10, 0)); // not sent yet
        backend.subcontract().attachSewing(admin, job.id(), sew.id());
        assertEquals(SubcontractStatus.SENT, backend.subcontract().send(admin, job.id()).status());
        fails(ErrorCode.BUSINESS_RULE, () -> backend.subcontract().postCost(admin, job.id())); // not received yet
        var received = backend.subcontract().receive(admin, key(), job.id(), 9, 1);
        assertEquals(SubcontractStatus.RECEIVED, received.status());
        assertEquals(9, backend.sewing().get(admin, sew.id()).completedQuantity());
        assertEquals(ProductionStatus.QUALITY_CONTROL, backend.production().get(admin, started.production()).status());

        assertEquals(5_000, backend.subcontract().postCost(admin, job.id()).amountMinor());
        assertTrue(backend.subcontract().costPosted(admin, job.id()));
        fails(ErrorCode.DUPLICATE_OPERATION, () -> backend.subcontract().postCost(admin, job.id()));
    }

    // ------------------------------------------------------------------ delivery tracking

    @Test
    void deliveryIsScheduledConfiguredAndConfirmed() {
        var shipped = shipped(5);
        long order = shipped.sewn().started().order().order();
        fails(ErrorCode.BUSINESS_RULE, () -> backend.fulfillment().scheduleOrder(admin, order, LocalDate.now().plusDays(2))); // fulfilled = closed
        fails(ErrorCode.BUSINESS_RULE, () -> backend.fulfillment().markDelivered(admin, shipped.shipment())); // no delivery details yet
        backend.fulfillment().configureDelivery(admin, shipped.shipment(), "Buyer", "Istanbul", LocalDate.now());
        assertTrue(backend.fulfillment().markDelivered(admin, shipped.shipment()).delivered());
        fails(ErrorCode.DUPLICATE_OPERATION, () -> backend.fulfillment().markDelivered(admin, shipped.shipment()));
        assertFalse(backend.fulfillment().timeline(admin, order, 50, 0).isEmpty());
    }

    @Test
    void overdueListsOpenOrdersPastTheirDueDate() {
        var order = confirmedOrder(5);
        backend.fulfillment().scheduleOrder(admin, order.order(), LocalDate.now().plusDays(1));
        assertEquals(LocalDate.now().plusDays(1), backend.fulfillment().schedule(admin, order.order()).orElseThrow().dueDate());
        assertTrue(backend.fulfillment().overdue(admin, LocalDate.now(), 10, 0).isEmpty());
        assertEquals(1, backend.fulfillment().overdue(admin, LocalDate.now().plusDays(5), 10, 0).size());
    }

    // ------------------------------------------------------------------ collections

    @Test
    void collectionsAndModelsRoundTrip() {
        var data = masterData();
        var collection = backend.collections().createCollection(admin, "SS27", "Summer 2027", "Spring/Summer");
        var model = backend.collections().createModel(admin, "M-1", "Crew neck", collection.id(), data.product(), "180 gsm jersey");
        assertEquals("Crew neck", backend.collections().getModel(admin, model.id()).name());
        assertEquals(1, backend.collections().listCollections(admin, 10, 0).size());
        backend.collections().updateCollection(admin, collection.id(), "SS27", "Summer 2027 final", "Spring/Summer");
        assertEquals("Summer 2027 final", backend.collections().getCollection(admin, collection.id()).name());
        fails(ErrorCode.DUPLICATE_OPERATION, () -> backend.collections().createCollection(admin, "SS27", "Copy", "Winter"));
        fails(ErrorCode.INVALID_INPUT, () -> backend.collections().createCollection(admin, "AW27", "No season", null));
    }

    // ------------------------------------------------------------------ history & reports

    @Test
    void activityHistoryAndReportsReflectOperations() {
        var shipped = shipped(5);
        var data = shipped.sewn().started().order().data();
        var events = backend.history().list(admin, null, null, 100, 0);
        assertFalse(events.isEmpty());
        assertTrue(backend.history().modules(admin).contains("Shipments"));
        assertFalse(backend.history().list(admin, "SH-1", null, 100, 0).isEmpty());
        var lines = backend.reports().orderFulfillment(admin, shipped.sewn().started().order().order(), 10, 0);
        assertEquals(5, lines.getFirst().shippedQuantity());
        assertEquals(0, lines.getFirst().remainingQuantity());
        assertFalse(backend.reports().inventoryBalances(admin, data.warehouse(), 10, 0).isEmpty());
    }

    @Test
    void fabricTraceLinksCuttingToTheReceiptThatSuppliedTheRoll() {
        var sewn = sewnProduction(4);
        var traces = backend.reports().fabricTrace(admin, sewn.started().production(), 10, 0);
        assertEquals(1, traces.size());
        var trace = traces.getFirst();
        assertEquals("CUT-1", trace.cuttingNumber());
        assertEquals("F-1", trace.materialCode());
        assertEquals("R1", trace.rollCode());
        assertEquals(6_000, trace.grossQuantity()); // 4 units × 1.5 m
        assertEquals(List.of("RC-R1"), trace.receiptKeys());
    }

    @Test
    void securityAuditRecordsSignInEvents() {
        fails(ErrorCode.AUTHENTICATION, () -> backend.auth().authenticate("admin", "wrong password 123".toCharArray()));
        var events = backend.reports().securityAudit(admin, 50, 0);
        assertTrue(events.stream().anyMatch(e -> e.eventType().equals("INITIAL_ADMIN_CREATED")));
        assertTrue(events.stream().anyMatch(e -> e.eventType().equals("LOGIN_SUCCEEDED")));
        var failed = events.stream().filter(e -> e.eventType().equals("LOGIN_FAILED")).findFirst().orElseThrow();
        assertNull(failed.actorUserId());       // nobody was signed in
        assertNotNull(failed.subjectUserId());  // but the targeted account is recorded
    }

    // ------------------------------------------------------------------ database

    @Test
    void backupCreatesAnOpenableCopy() {
        masterData();
        char[] backupPassword = "backup-passphrase-01".toCharArray();
        var target = folder.resolve("backups").resolve("copy.regulon-backup");
        var created = backend.backups().create(admin, target, backupPassword.clone());
        assertTrue(Files.exists(created));
        var copy = com.regulon.maintenance.application.BackupService.restore(created, backupPassword.clone(),
                TestDatabase.sibling(config));
        var restored = Backend.initialize(copy);
        var session = restored.auth().authenticate("admin", PASSWORD.clone());
        assertEquals(1, restored.customers().list(session).size());
        restored.auth().logout(session);
        fails(ErrorCode.BUSINESS_RULE, () -> backend.backups().create(admin, created, backupPassword.clone())); // never overwrites
    }

    @Test
    void reopeningAWorkspaceKeepsDataAndSchema() {
        masterData();
        var reopened = Backend.initialize(config);
        var session = reopened.auth().authenticate("admin", PASSWORD.clone());
        assertEquals(1, reopened.customers().list(session).size());
        reopened.auth().logout(session);
    }
}
