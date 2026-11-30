package com.regulon.sewing;

import com.regulon.common.domain.ErrorCode;
import com.regulon.cutting.domain.CuttingConsumptionInput;
import com.regulon.production.domain.ProductionStatus;
import com.regulon.routing.domain.Machine;
import com.regulon.routing.domain.RoutingStep;
import com.regulon.security.domain.Role;
import com.regulon.sewing.domain.SewingBoard;
import com.regulon.sewing.domain.SewingLine;
import com.regulon.sewing.domain.SewingOutputInput;
import com.regulon.support.BackendTest;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SewingLinesTest extends BackendTest {
    private static final LocalDate TODAY = LocalDate.now();

    /** 100 garments cut in two batches (60 + 40) with 8 standard minutes each; nothing received into sewing yet. */
    private record Cut(StartedProduction started, long first, long second) { }

    private Cut cut() {
        var started = startedProduction(100);
        backend.routing().saveRouting(admin, started.order().data().product(), List.of(new RoutingStep(null, "Assemble", Machine.OVERLOCK, 8_000)));
        long first = cutBatch(started, "CUT-1", 60), second = cutBatch(started, "CUT-2", 40);
        return new Cut(started, first, second);
    }

    private long cutBatch(StartedProduction started, String number, long quantity) {
        var batch = backend.cutting().create(admin, number, started.production(), quantity);
        var allocation = backend.cutting().allocate(admin, batch.id(), started.lot(), quantity * 1_500);
        backend.cutting().complete(admin, key(), batch.id(), quantity, List.of(new CuttingConsumptionInput(allocation.id(), quantity * 1_500, 0)));
        return batch.id();
    }

    private SewingLine line() { return backend.sewing().lines(admin).getFirst(); }

    @Test
    void migrationSeedsOneLineFromThePlanningCapacity() {
        var lines = backend.sewing().lines(admin);
        assertEquals(1, lines.size());
        assertEquals("LINE-1", lines.getFirst().code()); assertEquals(12, lines.getFirst().operators()); assertEquals(540, lines.getFirst().minutesPerDay());
        assertTrue(lines.getFirst().active());
    }

    @Test
    void receiveAllMovesEveryWaitingCutToTheLine() {
        var x = cut();
        var before = backend.sewing().board(admin, TODAY);
        assertEquals(2, before.waiting().size()); assertEquals(100, before.waitingFromCutting());
        var created = backend.sewing().receiveAll(admin, line().id(), List.of());
        assertEquals(2, created.size()); assertEquals("SEW-0001", created.getFirst().sewingNumber());
        var after = backend.sewing().board(admin, TODAY);
        assertTrue(after.waiting().isEmpty()); assertEquals(100, after.inSewing());
        assertTrue(after.work().stream().allMatch(w -> "LINE-1".equals(w.lineCode())));
        assertEquals(8_000L, after.work().getFirst().samMilli());
        fails(ErrorCode.BUSINESS_RULE, () -> backend.sewing().receiveAll(admin, line().id(), List.of()));
        assertEquals(ProductionStatus.SEWING, backend.production().get(admin, x.started().production()).status());
    }

    @Test
    void dailyOutputGridRecordsManyRecordsAndLineEfficiency() {
        var x = cut();
        backend.sewing().saveLines(admin, List.of(new SewingLine(line().id(), "LINE-1", "Line 1", 10, 480, true)));
        var records = backend.sewing().receiveAll(admin, line().id(), List.of());
        backend.sewing().recordOutputs(admin, key(), TODAY, List.of(new SewingOutputInput(records.get(0).id(), 60, 0, null),
                new SewingOutputInput(records.get(1).id(), 38, 2, "Needle damage")));
        var board = backend.sewing().board(admin, TODAY);
        assertEquals(98, board.outputToday()); assertTrue(board.work().isEmpty());
        var day = board.lines().getFirst();
        // 98 × 8 min = 784 earned minutes of 10 × 480 = 4 800 available: 16.33 %.
        assertEquals(98, day.output()); assertEquals(2, day.rejected()); assertEquals(784_000, day.earnedMilli());
        assertEquals(4_800, day.availableMinutes()); assertEquals(1_633, day.efficiencyBp());
        assertEquals(1_633, board.efficiencyBp());
        assertEquals(7, board.week().size());
        assertEquals(new SewingBoard.DayOutput(TODAY, 98, 2), board.week().getLast());
        assertEquals(ProductionStatus.QUALITY_CONTROL, backend.production().get(admin, x.started().production()).status());
    }

    @Test
    void targetFollowsTheLinesWorkAndCostingEfficiency() {
        cut();
        backend.sewing().saveLines(admin, List.of(new SewingLine(line().id(), "LINE-1", "Line 1", 10, 480, true)));
        backend.sewing().receiveAll(admin, line().id(), List.of());
        var day = backend.sewing().board(admin, TODAY).lines().getFirst();
        // 4 800 minutes × 80 % ÷ 8 minutes per garment.
        assertEquals(480L, day.targetPieces()); assertEquals(100, day.wip()); assertEquals(0, day.efficiencyBp());
    }

    @Test
    void oneFailingRowRejectsTheWholeEntry() {
        cut();
        var records = backend.sewing().receiveAll(admin, line().id(), List.of());
        fails(ErrorCode.BUSINESS_RULE, () -> backend.sewing().recordOutputs(admin, key(), TODAY, List.of(
                new SewingOutputInput(records.get(0).id(), 10, 0, null), new SewingOutputInput(records.get(1).id(), 41, 0, null))));
        assertEquals(0, backend.sewing().get(admin, records.get(0).id()).completedQuantity());
        assertEquals(0, backend.sewing().board(admin, TODAY).outputToday());
        fails(ErrorCode.INVALID_INPUT, () -> backend.sewing().recordOutputs(admin, key(), TODAY.plusDays(1), List.of(new SewingOutputInput(records.get(0).id(), 1, 0, null))));
        fails(ErrorCode.INVALID_INPUT, () -> backend.sewing().recordOutputs(admin, key(), TODAY, List.of(
                new SewingOutputInput(records.get(0).id(), 1, 0, null), new SewingOutputInput(records.get(0).id(), 1, 0, null))));
        fails(ErrorCode.INVALID_INPUT, () -> new SewingOutputInput(records.get(0).id(), 1, 1, null));
        var yesterday = backend.sewing().recordOutputs(admin, key(), TODAY.minusDays(1), List.of(new SewingOutputInput(records.get(0).id(), 5, 0, null)));
        assertEquals(5, yesterday.getFirst().completedQuantity());
        var week = backend.sewing().board(admin, TODAY).week();
        assertEquals(5, week.get(5).completed()); assertEquals(0, week.getLast().completed());
    }

    @Test
    void linesCanBeAddedMovedAndDeactivated() {
        var x = cut();
        var saved = backend.sewing().saveLines(admin, List.of(new SewingLine(0, "LINE-2", "Line 2", 8, 540, true)));
        assertEquals(2, saved.size());
        long second = saved.stream().filter(l -> l.code().equals("LINE-2")).findFirst().orElseThrow().id();
        var records = backend.sewing().receiveAll(admin, line().id(), List.of(x.first()));
        assertEquals(1, records.size()); assertEquals(1, backend.sewing().board(admin, TODAY).waiting().size());
        backend.sewing().assign(admin, records.getFirst().id(), second);
        assertEquals("LINE-2", backend.sewing().board(admin, TODAY).work().getFirst().lineCode());
        fails(ErrorCode.INVALID_INPUT, () -> backend.sewing().saveLines(admin, List.of(new SewingLine(0, "LINE-3", "A", 5, 480, true), new SewingLine(0, "line-3", "B", 5, 480, true))));
        long first = backend.sewing().lines(admin).stream().filter(l -> l.code().equals("LINE-1")).findFirst().orElseThrow().id();
        backend.sewing().saveLines(admin, List.of(new SewingLine(first, "LINE-1", "Line 1", 12, 540, false)));
        fails(ErrorCode.BUSINESS_RULE, () -> backend.sewing().receiveAll(admin, first, List.of()));
        fails(ErrorCode.BUSINESS_RULE, () -> backend.sewing().saveLines(admin, List.of(new SewingLine(second, "LINE-2", "Line 2", 8, 540, false))));
        var viewer = user("viewer", Role.VIEWER);
        fails(ErrorCode.AUTHORIZATION, () -> backend.sewing().receiveAll(viewer, second, List.of()));
        assertFalse(backend.sewing().board(viewer, TODAY).work().isEmpty());
    }

    @Test
    void singleEntriesStillWorkAndCountAsTodaysOutput() {
        var x = cut();
        var record = backend.sewing().receive(admin, "SEW-A", x.first(), 60);
        assertEquals("LINE-1", backend.sewing().board(admin, TODAY).work().getFirst().lineCode(), "the only line is chosen automatically");
        backend.sewing().recordProgress(admin, key(), record.id(), 20, 0, null);
        assertEquals(20, backend.sewing().board(admin, TODAY).outputToday());
    }
}
