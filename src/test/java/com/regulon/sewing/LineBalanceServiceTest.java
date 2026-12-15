package com.regulon.sewing;

import com.regulon.common.domain.ErrorCode;
import com.regulon.cutting.domain.CuttingConsumptionInput;
import com.regulon.materials.domain.BomComponentInput;
import com.regulon.routing.domain.Machine;
import com.regulon.routing.domain.RoutingStep;
import com.regulon.sewing.domain.CuttingBundle;
import com.regulon.sewing.domain.LineBalancer;
import com.regulon.sewing.domain.Operator;
import com.regulon.support.BackendTest;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Line balancing from real line data: operators, routing, scan history; and the routing lock while bundles are open. */
class LineBalanceServiceTest extends BackendTest {
    private static final LocalDate TODAY = LocalDate.now();
    private static final List<RoutingStep> ROUTING = List.of(new RoutingStep(null, "Join seams", Machine.OVERLOCK, 1_250),
            new RoutingStep(null, "Hem", Machine.COVERSTITCH, 400), new RoutingStep(null, "Press", Machine.IRON, 333));

    private record Floor(long product, long line, List<CuttingBundle> bundles) { }

    /** 20 pieces cut, received on the first line and bundled by 10; two operators on the line, one elsewhere. */
    private Floor floor() {
        var order = confirmedOrder(20);
        var data = order.data();
        var bom = backend.boms().createVersion(admin, data.variant(), "V1", List.of(new BomComponentInput(data.fabric(), 1_500)));
        long lot = receiveFabric(data, 40_000, "R1");
        var production = backend.production().create(admin, "PR-1", order.line(), bom.id(), 20, TODAY, TODAY.plusDays(5));
        backend.production().start(admin, production.id());
        backend.routing().saveRouting(admin, data.product(), ROUTING);
        var cut = backend.cutting().create(admin, "CUT-1", production.id(), 20);
        var allocation = backend.cutting().allocate(admin, cut.id(), lot, 30_000);
        backend.cutting().complete(admin, key(), cut.id(), 20, List.of(new CuttingConsumptionInput(allocation.id(), 30_000, 0)));
        long line = backend.sewing().lines(admin).getFirst().id();
        backend.sewing().receiveAll(admin, line, List.of(cut.id()));
        backend.bundles().saveOperators(admin, List.of(new Operator(0, "AYSE", "Ayşe Demir", line, true),
                new Operator(0, "MEHMET", "Mehmet Kaya", line, true), new Operator(0, "OTHER", "Off the line", null, true)));
        return new Floor(data.product(), line, backend.bundles().createBundles(admin, cut.id(), 10));
    }

    private void scan(String operator, String bundle, int position) { backend.bundles().scan(admin, key(), operator, bundle, position, 0, null); }

    @Test
    void balancesTheStyleOnTheLineWithItsOperatorsAndTheirExperience() {
        var floor = floor();
        String first = floor.bundles().getFirst().bundleCode();
        scan("MEHMET", first, 1);   // overlock: 12.5 earned minutes
        scan("AYSE", first, 2);     // coverstitch
        var plan = backend.balance().balance(admin, floor.line(), null);
        assertEquals(floor.product(), plan.style().productId(), "the style with work on the line is chosen");
        assertEquals(20, plan.style().wipPieces());
        var stations = plan.result().stations();
        assertEquals(2, stations.size(), "two operators on the line: OTHER is not on it");
        assertEquals(List.of("Join seams"), stations.get(0).operations().stream().map(LineBalancer.Operation::name).toList());
        assertEquals(1_250, plan.result().bottleneckMilli());
        assertEquals("MEHMET", stations.get(0).operators().getFirst().code(), "the overlock operator takes the overlock station");
        assertEquals("AYSE", stations.get(1).operators().getFirst().code());
        var mehmet = stations.get(0).operators().getFirst();
        assertEquals(12_500L, mehmet.experienceMilli().get("OVERLOCK"));
        int minutes = backend.sewing().lines(admin).getFirst().minutesPerDay();
        assertEquals(Integer.valueOf((int) Math.round(12_500 * 10.0 / minutes)), mehmet.efficiencyBp(), "12.5 earned minutes in one day");
        assertEquals(plan.result().piecesPerHour() * minutes / 60, plan.piecesPerDay());
    }

    @Test
    void refusesALineWithoutOperatorsOrAStyleWithoutOperations() {
        var floor = floor();
        long empty = backend.sewing().saveLines(admin, List.of(new com.regulon.sewing.domain.SewingLine(0, "LINE-2", "Line 2", 10, 480, true)))
                .stream().filter(l -> l.code().equals("LINE-2")).findFirst().orElseThrow().id();
        assertTrue(fails(ErrorCode.BUSINESS_RULE, () -> backend.balance().balance(admin, empty, null)).getMessage().contains("no active operators"));
        var other = backend.products().create(admin, "P-2", "No routing");
        fails(ErrorCode.BUSINESS_RULE, () -> backend.balance().balance(admin, floor.line(), other.id()));
        fails(ErrorCode.NOT_FOUND, () -> backend.balance().balance(admin, 999, null));
    }

    @Test
    void operationsCannotChangeWhileABundleIsHalfScanned() {
        var floor = floor();
        String bundle = floor.bundles().getFirst().bundleCode();
        scan("MEHMET", bundle, 1);
        var refused = fails(ErrorCode.BUSINESS_RULE, () -> backend.routing().saveRouting(admin, floor.product(), ROUTING.subList(0, 2)));
        assertTrue(refused.getMessage().contains("half scanned"), refused.getMessage());
        scan("AYSE", bundle, 2);
        scan("AYSE", bundle, 3);    // the bundle is finished; its pay and output are fixed
        assertEquals(2, backend.routing().saveRouting(admin, floor.product(), ROUTING.subList(0, 2)).steps().size());
    }
}
