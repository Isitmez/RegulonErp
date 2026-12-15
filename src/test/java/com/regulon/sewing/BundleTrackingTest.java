package com.regulon.sewing;

import com.regulon.common.domain.ErrorCode;
import com.regulon.common.infrastructure.database.Sql;
import com.regulon.cutting.domain.CuttingConsumptionInput;
import com.regulon.materials.domain.BomComponentInput;
import com.regulon.purchasing.domain.ReceiptLineInput;
import com.regulon.routing.domain.Machine;
import com.regulon.routing.domain.RoutingStep;
import com.regulon.security.domain.Role;
import com.regulon.sewing.domain.*;
import com.regulon.sewing.domain.SewingStatus;
import com.regulon.support.BackendTest;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Bundles, the scanning station, the link from a finished bundle to sewing output, and piece-rate pay. */
class BundleTrackingTest extends BackendTest {
    private static final LocalDate TODAY = LocalDate.now();
    /** Three operations: 1.250 + 0.400 + 0.333 standard minutes. */
    private static final List<RoutingStep> ROUTING = List.of(new RoutingStep(null, "Join seams", Machine.OVERLOCK, 1_250),
            new RoutingStep(null, "Hem", Machine.COVERSTITCH, 400), new RoutingStep(null, "Press", Machine.IRON, 333));

    /** A work order of 50 pieces: CUT-1 cut with 45 pieces from one fabric lot, CUT-2 (5 pieces) still planned. */
    private record Floor(long production, long product, long cut, long planned, long line) { }

    private Floor floor(String shade, boolean routing) {
        var order = confirmedOrder(50);
        var data = order.data();
        var bom = backend.boms().createVersion(admin, data.variant(), "V1", List.of(new BomComponentInput(data.fabric(), 1_500)));
        var purchase = backend.purchasing().create(admin, "PO-1", data.supplier());
        var line = backend.purchasing().addLine(admin, purchase.id(), data.fabric(), 100_000);
        backend.purchasing().placeOrder(admin, purchase.id());
        long lot = backend.purchasing().receive(admin, purchase.id(), "RC-1", data.warehouse(),
                List.of(new ReceiptLineInput(line.id(), "LOT", "R1", 100_000, shade))).lines().getFirst().lotId();
        var production = backend.production().create(admin, "PR-1", order.line(), bom.id(), 50, TODAY, TODAY.plusDays(5));
        backend.production().start(admin, production.id());
        if (routing) backend.routing().saveRouting(admin, data.product(), ROUTING);
        var cut = backend.cutting().create(admin, "CUT-1", production.id(), 45);
        var allocation = backend.cutting().allocate(admin, cut.id(), lot, 45 * 1_500);
        backend.cutting().complete(admin, key(), cut.id(), 45, List.of(new CuttingConsumptionInput(allocation.id(), 45 * 1_500, 0)));
        var planned = backend.cutting().create(admin, "CUT-2", production.id(), 5);
        return new Floor(production.id(), data.product(), cut.id(), planned.id(), backend.sewing().lines(admin).getFirst().id());
    }

    private Floor floor() { return floor("A12", true); }

    private void operators(Floor floor) {
        backend.bundles().saveOperators(admin, List.of(new Operator(0, "op-1", "Ayşe Demir", floor.line(), true),
                new Operator(0, "OP-2", "Fatma Kaya", floor.line(), true), new Operator(0, "OP-3", "Zeynep Ak", null, false)));
    }

    private long received(Floor floor) { return backend.sewing().receiveAll(admin, floor.line(), List.of(floor.cut())).getFirst().id(); }

    private ScanResult scan(String operator, String bundle, int position) { return scan(operator, bundle, position, 0, null); }

    private ScanResult scan(String operator, String bundle, int position, long rejected, String reason) {
        return backend.bundles().scan(admin, key(), operator, bundle, position, rejected, reason);
    }

    @Test
    void bundlingSplitsACompletedBatchOnceWithItsFabricShade() {
        var floor = floor();
        var bundles = backend.bundles().createBundles(admin, floor.cut(), 20);
        assertEquals(List.of(20L, 20L, 5L), bundles.stream().map(CuttingBundle::quantity).toList());
        assertEquals(45, bundles.stream().mapToLong(CuttingBundle::quantity).sum(), "bundles always add up to the cut pieces");
        assertEquals(List.of("BND-0001", "BND-0002", "BND-0003"), bundles.stream().map(CuttingBundle::bundleCode).toList());
        assertEquals(List.of(1, 2, 3), bundles.stream().map(CuttingBundle::sequence).toList());
        var first = bundles.getFirst();
        assertEquals("A12", first.shade()); assertEquals(3, first.bundles()); assertEquals("CUT-1", first.cuttingNumber());
        assertEquals("SO-1", first.orderNumber()); assertEquals("M", first.size()); assertEquals("BLUE", first.colour());
        assertEquals(3, first.operations()); assertEquals(0, first.done()); assertFalse(first.completed());

        fails(ErrorCode.BUSINESS_RULE, () -> backend.bundles().createBundles(admin, floor.cut(), 10));
        fails(ErrorCode.BUSINESS_RULE, () -> backend.bundles().createBundles(admin, floor.planned(), 5));
        fails(ErrorCode.INVALID_INPUT, () -> backend.bundles().createBundles(admin, floor.cut(), 1));
        fails(ErrorCode.INVALID_INPUT, () -> backend.bundles().createBundles(admin, floor.cut(), 101));
        fails(ErrorCode.NOT_FOUND, () -> backend.bundles().createBundles(admin, 999, 20));
        var batch = backend.bundles().batches(admin).stream().filter(b -> b.cuttingId() == floor.cut()).findFirst().orElseThrow();
        assertEquals(3, batch.bundles()); assertEquals(45, batch.quantity()); assertTrue(batch.routing()); assertEquals(0, batch.received());
        assertTrue(backend.bundles().batches(admin).stream().noneMatch(b -> b.cuttingId() == floor.planned()), "only completed batches");
        assertTrue(backend.history().list(admin, null, "Shop Floor", 10, 0).stream().anyMatch(e -> e.action().equals("BUNDLED")));
    }

    @Test
    void bundlesWithoutAShadedLotHaveNoShade() {
        var floor = floor(null, true);
        assertTrue(backend.bundles().createBundles(admin, floor.cut(), 50).stream().allMatch(b -> b.shade() == null));
    }

    @Test
    void operatorsHaveUniqueBadgesAndTheRateStartsFromTheCostingMinute() {
        var floor = floor();
        operators(floor);
        var saved = backend.bundles().operators(admin);
        assertEquals(List.of("OP-1", "OP-2", "OP-3"), saved.stream().map(Operator::code).toList(), "active first, badge upper case");
        assertFalse(saved.getLast().active());
        fails(ErrorCode.BUSINESS_RULE, () -> backend.bundles().saveOperators(admin, List.of(new Operator(0, "Op-2", "Another", null, true))));
        fails(ErrorCode.INVALID_INPUT, () -> backend.bundles().saveOperators(admin, List.of(new Operator(0, "X", "A", null, true), new Operator(0, "x", "B", null, true))));
        fails(ErrorCode.NOT_FOUND, () -> backend.bundles().saveOperators(admin, List.of(new Operator(0, "OP-9", "Lost", 999L, true))));
        fails(ErrorCode.INVALID_INPUT, () -> new Operator(0, "bad badge!", "A", null, true));
        var renamed = new Operator(saved.getFirst().id(), "OP-1", "Ayşe Yılmaz", null, true);
        assertEquals("Ayşe Yılmaz", backend.bundles().saveOperators(admin, List.of(renamed)).getFirst().name());
        assertEquals(450, backend.bundles().pieceRate(admin).minuteRateMinor(), "seeded from the costing minute cost");
        assertEquals(500, backend.bundles().savePieceRate(admin, 500).minuteRateMinor());
        fails(ErrorCode.INVALID_INPUT, () -> backend.bundles().savePieceRate(admin, -1));
    }

    @Test
    void payIsPiecesTimesStandardMinutesTimesRateRoundedHalfUp() {
        assertEquals(11_250, new PieceRate(450).pay(20, 1_250)); // 20 × 1.25 min × 4.50 TRY = 112.50 TRY
        assertEquals(1, new PieceRate(1).pay(1, 500));            // 0.5 kuruş rounds up
        assertEquals(0, new PieceRate(1).pay(1, 499));            // 0.499 kuruş rounds down
        assertEquals(2_997, new PieceRate(450).pay(20, 333));      // 2 997.0
        assertEquals(0, new PieceRate(0).pay(20, 1_250));
        fails(ErrorCode.INVALID_INPUT, () -> new PieceRate(1_000_000_001));

        var floor = floor();
        operators(floor);
        backend.bundles().createBundles(admin, floor.cut(), 20);
        var result = scan("OP-1", "BND-0001", 1);
        assertEquals(11_250, result.scan().payMinor());
        assertEquals("Join seams", result.scan().operationName()); assertEquals(Machine.OVERLOCK, result.scan().machine());
        assertEquals(20, result.scan().quantity()); assertEquals(floor.line(), result.scan().lineId()); assertEquals(TODAY, result.scan().workDate());
        assertEquals(20, result.tally().pieces()); assertEquals(25_000, result.tally().earnedMilli()); assertEquals(11_250, result.tally().payMinor());
        backend.bundles().savePieceRate(admin, 500);
        assertEquals(11_250, backend.bundles().operatorDay(admin, "op-1", TODAY).payMinor(), "pay is fixed at scan time");
        assertEquals(1_000, scan("OP-2", "BND-0003", 2).scan().payMinor()); // 5 × 0.4 × 5.00 TRY
    }

    @Test
    void scansFollowTheOperatorTheRoutingAndOnceEachOperation() {
        var floor = floor();
        operators(floor);
        backend.bundles().createBundles(admin, floor.cut(), 20);
        fails(ErrorCode.BUSINESS_RULE, () -> scan("OP-3", "BND-0001", 1));
        fails(ErrorCode.NOT_FOUND, () -> scan("OP-7", "BND-0001", 1));
        fails(ErrorCode.NOT_FOUND, () -> scan("OP-1", "BND-0099", 1));
        fails(ErrorCode.BUSINESS_RULE, () -> scan("OP-1", "BND-0001", 4));
        fails(ErrorCode.INVALID_INPUT, () -> scan("OP-1", "BND-0001", 0));
        fails(ErrorCode.INVALID_INPUT, () -> scan("OP-1", "BND-0001", 1, 2, null));
        var first = scan("op-1", "bnd-0001", 1);
        assertEquals("OP-1", first.scan().operatorCode());
        assertEquals(List.of(2, 3), first.card().remaining().stream().map(BundleCard.Step::position).toList());
        fails(ErrorCode.BUSINESS_RULE, () -> scan("OP-2", "BND-0001", 1));
        String key = key();
        backend.bundles().scan(admin, key, "OP-2", "BND-0001", 2, 0, null);
        fails(ErrorCode.DUPLICATE_OPERATION, () -> backend.bundles().scan(admin, key, "OP-2", "BND-0002", 2, 0, null));
        scan("OP-2", "BND-0002", 1, 15, "Wrong colour");
        fails(ErrorCode.BUSINESS_RULE, () -> scan("OP-2", "BND-0002", 2, 6, "Open seam"));
        var card = backend.bundles().card(admin, "BND-0001");
        assertEquals(2, card.bundle().done()); assertEquals(1, card.remaining().size()); assertEquals("Press", card.remaining().getFirst().name());
    }

    @Test
    void aStyleWithoutRoutingCannotBeScanned() {
        var floor = floor("A12", false);
        operators(floor);
        backend.bundles().createBundles(admin, floor.cut(), 20);
        var failure = fails(ErrorCode.BUSINESS_RULE, () -> scan("OP-1", "BND-0001", 1));
        assertTrue(failure.getMessage().contains("routing"));
    }

    @Test
    void theLastOperationPostsTheBundlesGoodPiecesAndRejectsToSewing() {
        var floor = floor();
        operators(floor);
        long record = received(floor);
        backend.bundles().createBundles(admin, floor.cut(), 20);
        scan("OP-1", "BND-0001", 1, 1, "Open seam");
        scan("OP-2", "BND-0001", 3);
        assertEquals(0, backend.sewing().get(admin, record).completedQuantity(), "nothing posted before the last operation");
        var last = scan("OP-2", "BND-0001", 2, 1, "Needle hole");
        assertTrue(last.card().completed()); assertTrue(last.card().remaining().isEmpty());
        var sewing = backend.sewing().get(admin, record);
        assertEquals(18, sewing.completedQuantity()); assertEquals(2, sewing.rejectedQuantity()); assertEquals(SewingStatus.IN_PROGRESS, sewing.status());
        var progress = backend.sewing().history(admin, record).getLast();
        assertEquals("BUNDLE:BND-0001", progress.operationKey()); assertEquals("Open seam; Needle hole", progress.rejectionReason());
        var board = backend.sewing().board(admin, TODAY);
        assertEquals(18, board.outputToday());
        assertEquals(18, board.lines().getFirst().output(), "counted on the record's line");
        fails(ErrorCode.BUSINESS_RULE, () -> scan("OP-1", "BND-0001", 1));
        assertTrue(backend.history().list(admin, null, "Shop Floor", 10, 0).stream().anyMatch(e -> e.action().equals("BUNDLE_COMPLETED")));

        // The other two bundles finish the batch: 45 pieces processed, the record is complete.
        for (var bundle : List.of("BND-0002", "BND-0003")) for (int p = 1; p <= 3; p++) scan("OP-1", bundle, p);
        sewing = backend.sewing().get(admin, record);
        assertEquals(43, sewing.completedQuantity()); assertEquals(2, sewing.rejectedQuantity()); assertEquals(SewingStatus.COMPLETED, sewing.status());
        assertEquals(3, backend.bundles().batches(admin).stream().filter(b -> b.cuttingId() == floor.cut()).findFirst().orElseThrow().completedBundles());
    }

    @Test
    void theFinalScanIsRefusedUntilTheBatchIsReceivedIntoSewing() {
        var floor = floor();
        operators(floor);
        backend.bundles().createBundles(admin, floor.cut(), 20);
        scan("OP-1", "BND-0001", 1);
        scan("OP-1", "BND-0001", 2);
        var failure = fails(ErrorCode.BUSINESS_RULE, () -> scan("OP-2", "BND-0001", 3));
        assertTrue(failure.getMessage().contains("Receive this batch into sewing first"));
        assertEquals(1, backend.bundles().card(admin, "BND-0001").remaining().size(), "the refused scan was not kept");
        assertEquals(0, backend.bundles().operatorDay(admin, "OP-2", TODAY).pieces());
        long record = received(floor);
        assertTrue(scan("OP-2", "BND-0001", 3).card().completed());
        assertEquals(20, backend.sewing().get(admin, record).completedQuantity());
    }

    @Test
    void bundledBatchesRefuseManualOutputAndHandEnteredBatchesRefuseBundles() {
        var floor = floor();
        long record = received(floor);
        backend.bundles().createBundles(admin, floor.cut(), 20);
        var failure = fails(ErrorCode.BUSINESS_RULE, () -> backend.sewing().recordProgress(admin, key(), record, 5, 0, null));
        assertTrue(failure.getMessage().contains("tracked by bundle scans"));
        fails(ErrorCode.BUSINESS_RULE, () -> backend.sewing().recordOutputs(admin, key(), TODAY, List.of(new SewingOutputInput(record, 5, 0, null))));
        assertEquals(0, backend.sewing().get(admin, record).completedQuantity());
    }

    @Test
    void aBatchWithHandEnteredOutputCannotBeBundled() {
        var floor = floor();
        long record = received(floor);
        backend.sewing().recordProgress(admin, key(), record, 5, 0, null);
        fails(ErrorCode.BUSINESS_RULE, () -> backend.bundles().createBundles(admin, floor.cut(), 20));
    }

    @Test
    void supervisorsUndoTodaysScansOfUnfinishedBundlesOnly() {
        var floor = floor();
        operators(floor);
        received(floor);
        backend.bundles().createBundles(admin, floor.cut(), 20);
        var mistake = scan("OP-1", "BND-0002", 1);
        var card = backend.bundles().undo(admin, mistake.scan().id());
        assertEquals(3, card.remaining().size());
        assertEquals(0, backend.bundles().operatorDay(admin, "OP-1", TODAY).payMinor());
        fails(ErrorCode.NOT_FOUND, () -> backend.bundles().undo(admin, mistake.scan().id()));
        assertTrue(backend.history().list(admin, null, "Shop Floor", 10, 0).stream().anyMatch(e -> e.action().equals("SCAN_UNDONE")));

        // A scan of a finished bundle stays.
        ScanResult done = null;
        for (int p = 1; p <= 3; p++) done = scan("OP-1", "BND-0001", p);
        long finished = done.scan().id();
        fails(ErrorCode.BUSINESS_RULE, () -> backend.bundles().undo(admin, finished));

        // Yesterday's scan stays (written directly: the station always dates scans today).
        long bundle = backend.bundles().card(admin, "BND-0003").bundle().id();
        long operator = backend.bundles().operators(admin).getFirst().id();
        long old = backend.transactions().inTransaction(c -> Sql.insert(c, """
                INSERT INTO bundle_scans(operation_key, bundle_id, operator_id, position, operation_name, machine, sam_milli, quantity, rejected,
                                         reject_reason, pay_minor, line_id, work_date, scanned_by)
                VALUES ('old', ?, ?, 1, 'Join seams', 'OVERLOCK', 1250, 5, 0, NULL, 2813, NULL, ?, 1)""", bundle, operator, TODAY.minusDays(1)));
        fails(ErrorCode.BUSINESS_RULE, () -> backend.bundles().undo(admin, old));

        var viewer = user("viewer", Role.VIEWER);
        long fresh = scan("OP-2", "BND-0003", 2).scan().id();
        fails(ErrorCode.AUTHORIZATION, () -> backend.bundles().undo(viewer, fresh));
    }

    @Test
    void payrollTotalsPiecesMinutesAndPayPerOperatorAndOperation() {
        var floor = floor();
        operators(floor);
        received(floor);
        backend.bundles().createBundles(admin, floor.cut(), 20);
        scan("OP-1", "BND-0001", 1);              // 20 × 1.250 = 25.000 min, 112.50
        scan("OP-1", "BND-0002", 1);              // 20 × 1.250 = 25.000 min, 112.50
        scan("OP-2", "BND-0001", 2, 1, "Stain");  // 20 × 0.400 =  8.000 min,  36.00
        scan("OP-2", "BND-0001", 3);              // 20 × 0.333 =  6.660 min,  29.97
        var payroll = backend.bundles().payroll(admin, TODAY.minusDays(6), TODAY);
        assertEquals(450, payroll.minuteRateMinor());
        assertEquals(2, payroll.operators().size());
        var first = payroll.operators().getFirst();
        assertEquals("OP-1", first.code()); assertEquals("LINE-1", first.lineCode());
        assertEquals(2, first.scans()); assertEquals(40, first.pieces()); assertEquals(50_000, first.earnedMilli()); assertEquals(22_500, first.payMinor());
        var second = payroll.operators().getLast();
        assertEquals(40, second.pieces()); assertEquals(1, second.rejected()); assertEquals(14_660, second.earnedMilli()); assertEquals(6_597, second.payMinor());
        assertEquals(80, payroll.pieces()); assertEquals(64_660, payroll.earnedMilli()); assertEquals(29_097, payroll.payMinor());
        assertEquals(3, payroll.details().size());
        var join = payroll.details().getFirst();
        assertEquals("Join seams", join.operationName()); assertEquals(2, join.scans()); assertEquals(22_500, join.payMinor());
        assertEquals(List.of("Hem", "Press"), payroll.details().subList(1, 3).stream().map(Payroll.OperationPay::operationName).toList());
        assertTrue(backend.bundles().payroll(admin, TODAY.plusDays(1), TODAY.plusDays(2)).operators().isEmpty());
        fails(ErrorCode.INVALID_INPUT, () -> backend.bundles().payroll(admin, TODAY, TODAY.minusDays(1)));
        fails(ErrorCode.INVALID_INPUT, () -> backend.bundles().payroll(admin, TODAY.minusDays(400), TODAY));

        var tally = backend.bundles().operatorDay(admin, "op-2", TODAY);
        assertEquals("OP-2", tally.operator().code()); assertEquals(40, tally.pieces()); assertEquals(14_660, tally.earnedMilli());
        assertEquals(6_597, tally.payMinor()); assertEquals(2, tally.scans().size()); assertEquals(3, tally.scans().getFirst().position(), "newest first");
        assertEquals(4, backend.bundles().scans(admin, TODAY).size());
    }

    @Test
    void readingNeedsReadOperationsAndChangesNeedManageProduction() {
        var floor = floor();
        operators(floor);
        received(floor);
        backend.bundles().createBundles(admin, floor.cut(), 20);
        var viewer = user("viewer", Role.VIEWER);
        assertEquals(3, backend.bundles().operators(viewer).size());
        assertFalse(backend.bundles().batches(viewer).isEmpty());
        assertEquals(3, backend.bundles().bundles(viewer, floor.cut()).size());
        assertEquals(3, backend.bundles().card(viewer, "BND-0001").steps().size());
        assertNotNull(backend.bundles().payroll(viewer, TODAY, TODAY));
        assertEquals(450, backend.bundles().pieceRate(viewer).minuteRateMinor());
        fails(ErrorCode.AUTHORIZATION, () -> backend.bundles().saveOperators(viewer, List.of(new Operator(0, "OP-8", "New", null, true))));
        fails(ErrorCode.AUTHORIZATION, () -> backend.bundles().savePieceRate(viewer, 1));
        fails(ErrorCode.AUTHORIZATION, () -> backend.bundles().createBundles(viewer, floor.cut(), 20));
        fails(ErrorCode.AUTHORIZATION, () -> backend.bundles().scan(viewer, key(), "OP-1", "BND-0001", 1, 0, null));
        var manager = user("manager", Role.PRODUCTION_MANAGER);
        assertEquals(20, backend.bundles().scan(manager, key(), "OP-1", "BND-0001", 1, 0, null).scan().quantity());
    }
}
