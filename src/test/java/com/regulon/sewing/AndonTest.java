package com.regulon.sewing;

import com.regulon.common.domain.ErrorCode;
import com.regulon.cutting.domain.CuttingConsumptionInput;
import com.regulon.routing.domain.Machine;
import com.regulon.routing.domain.RoutingStep;
import com.regulon.security.domain.Role;
import com.regulon.sewing.domain.LineAndon;
import com.regulon.sewing.domain.SewingBoard;
import com.regulon.sewing.domain.SewingLine;
import com.regulon.sewing.domain.SewingOutputInput;
import com.regulon.sewing.domain.SewingRecord;
import com.regulon.support.BackendTest;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AndonTest extends BackendTest {
    private static final LocalDate TODAY = LocalDate.now();

    /**
     * 100 garments of 8 standard minutes cut in two batches (60 + 40) and received on LINE-1 (10 operators × 480 min),
     * so the line's target is 4 800 min × 80 % ÷ 8 min = 480 pieces, 60 per working hour.
     */
    private List<SewingRecord> onTheLine() {
        var started = startedProduction(100);
        backend.routing().saveRouting(admin, started.order().data().product(), List.of(new RoutingStep(null, "Assemble", Machine.OVERLOCK, 8_000)));
        for (var batch : List.of(new long[]{1, 60}, new long[]{2, 40})) {
            var cut = backend.cutting().create(admin, "CUT-" + batch[0], started.production(), batch[1]);
            var allocation = backend.cutting().allocate(admin, cut.id(), started.lot(), batch[1] * 1_500);
            backend.cutting().complete(admin, key(), cut.id(), batch[1], List.of(new CuttingConsumptionInput(allocation.id(), batch[1] * 1_500, 0)));
        }
        backend.sewing().saveLines(admin, List.of(new SewingLine(line().id(), "LINE-1", "Line 1", 10, 480, true)));
        return backend.sewing().receiveAll(admin, line().id(), List.of());
    }

    private SewingLine line() { return backend.sewing().lines(admin).getFirst(); }

    @Test
    void hourlyOutputAddsUpToTheBoardsLineDay() {
        var records = onTheLine();
        int before = LocalTime.now().getHour();
        backend.sewing().recordOutputs(admin, key(), TODAY, List.of(new SewingOutputInput(records.get(0).id(), 30, 2, "Needle damage")));
        int after = LocalTime.now().getHour();
        var andon = backend.andon().line(admin, line().id(), TODAY);
        var board = backend.sewing().board(admin, TODAY).lines().getFirst();

        assertEquals(board, andon.today(), "target, output, efficiency and WIP come from the sewing board");
        assertEquals(30, andon.today().output()); assertEquals(2, andon.today().rejected()); assertEquals(68, andon.today().wip());
        assertEquals(1, andon.hours().size());
        var hour = andon.hours().getFirst();
        assertTrue(hour.hour() == before || hour.hour() == after, "output is bucketed in the local hour it was entered");
        assertEquals(30, andon.hours().stream().mapToLong(LineAndon.Hour::completed).sum());
        assertEquals(2, andon.hours().stream().mapToLong(LineAndon.Hour::rejected).sum());
        assertEquals(480L, andon.today().targetPieces()); assertEquals(60.0, andon.hourlyTarget());
        // CUT-2's 40 pieces outnumber the 28 left of CUT-1.
        assertEquals(records.get(1).id(), andon.current().recordId());
        // 30 pieces in the first hour against 60 due: half the target pace.
        assertEquals(5_000, andon.paceBp()); assertEquals(LineAndon.Pace.RED, andon.pace());
        assertEquals(List.of(andon), backend.andon().lines(admin, TODAY));
    }

    @Test
    void aPastDayIsMeasuredAgainstTheWholeTargetAndKeepsItsOwnHours() {
        var records = onTheLine();
        var yesterday = TODAY.minusDays(1);
        backend.sewing().recordOutputs(admin, key(), yesterday, List.of(new SewingOutputInput(records.get(1).id(), 24, 0, null)));
        var past = backend.andon().line(admin, line().id(), yesterday);
        assertEquals(24, past.today().output()); assertEquals(24, past.hours().getFirst().completed());
        assertEquals(500, past.paceBp(), "24 of the day's 480 target pieces");
        var today = backend.andon().line(admin, line().id(), TODAY);
        assertEquals(0, today.today().output()); assertTrue(today.hours().isEmpty());
        assertNull(today.paceBp(), "no pace before the first output of the day"); assertEquals(LineAndon.Pace.NONE, today.pace());
    }

    @Test
    void paceBandsFollowTheTargetPace() {
        var day = new SewingBoard.LineDay(new SewingLine(1, "L-1", "Line", 10, 480, true), 0, 0, 0, 4_800, null, 480L, 0);
        assertEquals(LineAndon.Pace.GREEN, new LineAndon(TODAY, day, null, List.of(), 8_500).pace());
        assertEquals(LineAndon.Pace.AMBER, new LineAndon(TODAY, day, null, List.of(), 8_499).pace());
        assertEquals(LineAndon.Pace.AMBER, new LineAndon(TODAY, day, null, List.of(), 6_000).pace());
        assertEquals(LineAndon.Pace.RED, new LineAndon(TODAY, day, null, List.of(), 5_999).pace());
    }

    @Test
    void onlyActiveLinesAreShownAndUnknownLinesAreRefused() {
        onTheLine();
        var saved = backend.sewing().saveLines(admin, List.of(new SewingLine(0, "LINE-2", "Line 2", 8, 540, false)));
        long idle = saved.stream().filter(l -> l.code().equals("LINE-2")).findFirst().orElseThrow().id();
        var all = backend.andon().lines(admin, TODAY);
        assertEquals(List.of("LINE-1"), all.stream().map(a -> a.line().code()).toList());
        fails(ErrorCode.NOT_FOUND, () -> backend.andon().line(admin, 9_999, TODAY));
        fails(ErrorCode.BUSINESS_RULE, () -> backend.andon().line(admin, idle, TODAY));
        fails(ErrorCode.INVALID_INPUT, () -> backend.andon().line(admin, line().id(), null));
    }

    @Test
    void everyRoleMayWatchButASignedOutSessionMayNot() {
        onTheLine();
        var viewer = user("viewer", Role.VIEWER);
        assertEquals(1, backend.andon().lines(viewer, TODAY).size());
        assertEquals("LINE-1", backend.andon().line(viewer, line().id(), TODAY).line().code());
        backend.auth().logout(viewer);
        fails(ErrorCode.AUTHENTICATION, () -> backend.andon().lines(viewer, TODAY));
        fails(ErrorCode.AUTHENTICATION, () -> backend.andon().line(viewer, line().id(), TODAY));
    }
}
