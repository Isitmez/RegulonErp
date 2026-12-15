package com.regulon.quality;

import com.regulon.common.domain.ErrorCode;
import com.regulon.quality.domain.*;
import com.regulon.security.domain.Role;
import com.regulon.support.BackendTest;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class QualityDefectsTest extends BackendTest {
    private static final LocalDate TODAY = LocalDate.now();

    // ------------------------------------------------------------------ AQL tables

    @Test
    void samplingPlansFollowTheStandardTable() {
        assertPlan(Aql.plan(150, AqlLevel.AQL_2_5), 'F', 20, 1);
        assertPlan(Aql.plan(500, AqlLevel.AQL_2_5), 'H', 50, 3);
        assertPlan(Aql.plan(1_200, AqlLevel.AQL_4_0), 'J', 80, 7);
        assertPlan(Aql.plan(3_000, AqlLevel.AQL_2_5), 'K', 125, 7);
        assertPlan(Aql.plan(30, AqlLevel.AQL_2_5), 'C', 5, 0);     // arrow up from D to the 0/1 plan
        assertPlan(Aql.plan(60, AqlLevel.AQL_2_5), 'F', 20, 1);    // arrow down from E to the first 1/2 plan
        assertPlan(Aql.plan(5, AqlLevel.AQL_6_5), 'A', 2, 0);
        assertPlan(Aql.plan(200_000, AqlLevel.AQL_0_65), 'P', 800, 10);
        assertPlan(Aql.plan(600_000, AqlLevel.AQL_6_5), 'L', 200, 21); // arrow up at the bottom of the column
        assertEquals('Q', Aql.codeLetter(600_000));
        fails(ErrorCode.INVALID_INPUT, () -> Aql.codeLetter(0));
    }

    private static void assertPlan(Aql.Plan plan, char letter, int sample, int accept) {
        assertEquals(letter, plan.codeLetter()); assertEquals(sample, plan.sampleSize());
        assertEquals(accept, plan.accept()); assertEquals(accept + 1, plan.reject());
    }

    @Test
    void auditVerdictsUseSeverity() {
        var plan = Aql.audit(150, AqlLevel.AQL_2_5, AqlLevel.AQL_4_0);
        assertEquals(20, plan.sampleSize());
        assertEquals(Verdict.PASS, plan.verdict(0, 1, 2));
        assertEquals(Verdict.FAIL, plan.verdict(0, 2, 0));
        assertEquals(Verdict.FAIL, plan.verdict(0, 0, 3));
        assertEquals(Verdict.FAIL, plan.verdict(1, 0, 0), "critical defects are never accepted");
        var small = Aql.audit(4, AqlLevel.AQL_2_5, AqlLevel.AQL_4_0);
        assertEquals(4, small.sampleSize()); assertTrue(small.fullInspection());
    }

    // ------------------------------------------------------------------ catalogue

    private long defect(String code) {
        return backend.quality().catalogue(admin, true).stream().filter(d -> d.code().equals(code)).findFirst().orElseThrow().id();
    }

    @Test
    void catalogueIsSeededAndManaged() {
        var catalogue = backend.quality().catalogue(admin, false);
        assertEquals(31, catalogue.size());
        assertTrue(catalogue.stream().anyMatch(d -> d.severity() == Severity.CRITICAL));
        var created = backend.quality().createDefect(admin, "emb-loose", "Loose embroidery", DefectCategory.PRINT, Severity.MINOR);
        assertEquals("EMB-LOOSE", created.code());
        fails(ErrorCode.DUPLICATE_OPERATION, () -> backend.quality().createDefect(admin, "EMB-LOOSE", "Again", DefectCategory.PRINT, Severity.MINOR));
        var off = backend.quality().updateDefect(admin, created.id(), "Loose embroidery threads", DefectCategory.PRINT, Severity.MAJOR, false);
        assertEquals("EMB-LOOSE", off.code()); assertFalse(off.active()); assertEquals(Severity.MAJOR, off.severity());
        assertEquals(31, backend.quality().catalogue(admin, false).size());
        assertEquals(32, backend.quality().catalogue(admin, true).size());
    }

    // ------------------------------------------------------------------ recording inspections

    private long inspection(long pieces) {
        var sewn = sewnProduction(pieces);
        return backend.quality().createInspection(admin, "QC-1", sewn.sewing(), sewn.started().order().data().warehouse(), pieces).id();
    }


    @Test
    void passingAuditWithDecisionComposesTheReasonAndApprovesStock() {
        long id = inspection(150);
        var defects = new LinkedHashMap<Long, Long>();
        defects.put(defect("SEW-BROKEN"), 1L); defects.put(defect("FIN-THREADS"), 2L);
        var outcome = backend.quality().recordInspection(admin, key(), id, 149, 1, defects, AqlLevel.AQL_2_5, AqlLevel.AQL_4_0);
        assertEquals(Verdict.PASS, outcome.audit().verdict());
        assertEquals(20, outcome.audit().sampleSize());
        assertEquals(1, outcome.audit().majorFound()); assertEquals(2, outcome.audit().minorFound());
        assertEquals(InspectionStatus.COMPLETED, outcome.inspection().status());
        assertEquals(149, outcome.inspection().acceptedQuantity());
        assertEquals("Broken stitch ×1, Untrimmed threads ×2", backend.quality().history(admin, id).getFirst().rejectionReason());
        assertEquals(2, outcome.defects().size());
    }

    @Test
    void failedLotIsAuditedFirstAndDecidedAfterSorting() {
        long id = inspection(100);
        var outcome = backend.quality().recordInspection(admin, key(), id, 0, 0, Map.of(defect("FAB-HOLE"), 3L), AqlLevel.AQL_2_5, AqlLevel.AQL_4_0);
        assertEquals(Verdict.FAIL, outcome.audit().verdict());
        assertEquals(InspectionStatus.PENDING, outcome.inspection().status());
        var sorted = backend.quality().recordInspection(admin, key(), id, 95, 5, Map.of(defect("FAB-HOLE"), 2L), null, null);
        assertEquals(InspectionStatus.COMPLETED, sorted.inspection().status());
        assertEquals(5L, sorted.defects().getFirst().quantity(), "defect counts accumulate on the inspection");
        assertEquals(Verdict.FAIL, sorted.audit().verdict(), "the audit stays as recorded");
    }

    @Test
    void recordingRules() {
        long id = inspection(50);
        long hole = defect("FAB-HOLE");
        fails(ErrorCode.INVALID_INPUT, () -> backend.quality().recordInspection(admin, key(), id, 49, 1, Map.of(), null, null));
        fails(ErrorCode.INVALID_INPUT, () -> backend.quality().recordInspection(admin, key(), id, 0, 0, Map.of(), null, null));
        fails(ErrorCode.INVALID_INPUT, () -> backend.quality().recordInspection(admin, key(), id, 0, 0, Map.of(hole, 1L), AqlLevel.AQL_2_5, null));
        var pilling = backend.quality().catalogue(admin, true).stream().filter(d -> d.code().equals("FAB-PILLING")).findFirst().orElseThrow();
        backend.quality().updateDefect(admin, pilling.id(), pilling.name(), pilling.category(), pilling.severity(), false);
        fails(ErrorCode.BUSINESS_RULE, () -> backend.quality().recordInspection(admin, key(), id, 0, 0, Map.of(pilling.id(), 1L), null, null));
        fails(ErrorCode.BUSINESS_RULE, () -> backend.quality().recordInspection(admin, key(), id, 60, 0, Map.of(), null, null));
        assertTrue(backend.quality().outcome(admin, id).defects().isEmpty(), "rejected calls log nothing");
    }

    // ------------------------------------------------------------------ open work and statistics

    @Test
    void workListsPiecesToInspectAndOpenInspections() {
        var sewn = sewnProduction(40);
        var work = backend.quality().work(admin);
        assertEquals(1, work.toInspect().size());
        assertEquals(40, work.toInspect().getFirst().pieces());
        backend.quality().createInspection(admin, "QC-1", sewn.sewing(), sewn.started().order().data().warehouse(), 30);
        work = backend.quality().work(admin);
        assertEquals(10, work.toInspect().getFirst().pieces());
        assertEquals(1, work.open().size());
        assertEquals("P-1", work.open().getFirst().productCode());
    }

    @Test
    void statsBuildParetoYieldAndVerdicts() {
        long id = inspection(150);
        backend.quality().recordInspection(admin, key(), id, 140, 10,
                Map.of(defect("SEW-BROKEN"), 6L, defect("FAB-STAIN"), 3L, defect("FIN-THREADS"), 4L), AqlLevel.AQL_2_5, AqlLevel.AQL_4_0);
        var stats = backend.quality().stats(admin, TODAY.minusDays(1), TODAY.plusDays(1));
        assertEquals(1, stats.inspections());
        assertEquals(150, stats.inspectedPieces()); assertEquals(140, stats.acceptedPieces()); assertEquals(10, stats.rejectedPieces());
        assertEquals(9_333, stats.firstPassYieldBp());
        assertEquals(0, stats.auditsPassed()); assertEquals(1, stats.auditsFailed());
        assertEquals(List.of("SEW-BROKEN", "FIN-THREADS", "FAB-STAIN"), stats.pareto().stream().map(d -> d.type().code()).toList());
        assertEquals(13, stats.totalDefects());
        assertEquals(Map.of(DefectCategory.SEWING, 6L, DefectCategory.FINISHING, 4L, DefectCategory.FABRIC, 3L), stats.byCategory());
        assertEquals(13, stats.products().getFirst().defects());
        assertEquals(Verdict.FAIL, stats.recent().getFirst().audit().verdict());
        assertNull(backend.quality().stats(admin, TODAY.minusYears(2), TODAY.minusYears(1)).firstPassYieldBp());
    }

    @Test
    void viewersCannotRecordOrEditTheCatalogue() {
        long id = inspection(20);
        var viewer = user("viewer", Role.VIEWER);
        fails(ErrorCode.AUTHORIZATION, () -> backend.quality().recordInspection(viewer, key(), id, 20, 0, Map.of(), null, null));
        fails(ErrorCode.AUTHORIZATION, () -> backend.quality().createDefect(viewer, "X", "X", DefectCategory.OTHER, Severity.MINOR));
        assertEquals(31, backend.quality().catalogue(viewer, false).size());
        assertNotNull(backend.quality().stats(viewer, TODAY, TODAY));
    }
}
