package com.regulon.production;

import com.regulon.common.domain.ErrorCode;
import com.regulon.inventory.domain.MaterialUnit;
import com.regulon.materials.domain.BomComponentInput;
import com.regulon.numbering.DocumentType;
import com.regulon.production.domain.*;
import com.regulon.routing.domain.Machine;
import com.regulon.routing.domain.RoutingStep;
import com.regulon.security.domain.Role;
import com.regulon.support.BackendTest;
import org.junit.jupiter.api.Test;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ProductionPlanningTest extends BackendTest {
    private static final LocalDate MONDAY = LocalDate.now().with(TemporalAdjusters.next(DayOfWeek.MONDAY));

    // ------------------------------------------------------------------ numbering

    @Test
    void numbersContinueFromTheHighestNumericSuffix() {
        assertEquals("SO-0001", backend.numbering().next(admin, DocumentType.ORDER));
        var customer = backend.customers().create(admin, "C-1", "Buyer", null, null);
        backend.orders().create(admin, "SO-0001", customer.id());
        backend.orders().create(admin, "SO-0007", customer.id());
        backend.orders().create(admin, "SO-ABC", customer.id());
        backend.orders().create(admin, "DEMO-SO-9", customer.id());
        assertEquals("SO-0008", backend.numbering().next(admin, DocumentType.ORDER));
        assertEquals("PR-0001", backend.numbering().next(admin, DocumentType.PRODUCTION));
        assertEquals("CUT-0001", backend.numbering().next(admin, DocumentType.CUTTING));
    }

    // ------------------------------------------------------------------ calendar

    @Test
    void workingDaysAndDurations() {
        var saturday = MONDAY.plusDays(5);
        assertTrue(ProductionCalendar.workday(saturday, 6));
        assertFalse(ProductionCalendar.workday(saturday, 5));
        assertEquals(MONDAY.plusDays(7), ProductionCalendar.firstWorkday(MONDAY.plusDays(6), 6)); // Sunday → Monday
        assertEquals(MONDAY.plusDays(7), ProductionCalendar.end(MONDAY, 7, 6));   // Mon..Sat + next Mon
        assertEquals(MONDAY.plusDays(8), ProductionCalendar.end(MONDAY, 7, 5));   // Mon..Fri + Mon, Tue
        var line = new CapacitySettings(12, 540, 6);
        assertEquals(2, ProductionCalendar.days(1_000, 6_300L, 8_000, line));    // 7875 min over 6480 min/day
        assertEquals(1, ProductionCalendar.days(10, 6_300L, 8_000, line));
        assertEquals(ProductionCalendar.DEFAULT_DAYS, ProductionCalendar.days(1_000, null, 8_000, line));
        fails(ErrorCode.INVALID_INPUT, () -> new CapacitySettings(0, 540, 6));
    }

    // ------------------------------------------------------------------ one-click planning

    private record Scenario(long order, long routed, long plain, long noBom) { }

    /** Confirmed order: 1000 of a product with 6.3 min of operations, 200 of one without operations, 50 of a variant without BOM. */
    private Scenario scenario() {
        var customer = backend.customers().create(admin, "C-1", "Buyer", null, null);
        long fabric = backend.materials().create(admin, "FAB", "Jersey", MaterialUnit.METER).id();
        var tee = backend.products().create(admin, "TEE", "Tee");
        var teeM = backend.products().createVariant(admin, tee.id(), "TEE-M", "M", "WHITE");
        var teeL = backend.products().createVariant(admin, tee.id(), "TEE-L", "L", "WHITE");
        backend.boms().createVersion(admin, teeM.id(), "V1", List.of(new BomComponentInput(fabric, 1_200)));
        backend.routing().saveRouting(admin, tee.id(), List.of(new RoutingStep(null, "Sew", Machine.OVERLOCK, 6_300)));
        var bag = backend.products().create(admin, "BAG", "Bag");
        var bagOne = backend.products().createVariant(admin, bag.id(), "BAG-1", "ONE", "NATURAL");
        backend.boms().createVersion(admin, bagOne.id(), "V1", List.of(new BomComponentInput(fabric, 500)));
        var order = backend.orders().create(admin, "SO-1", customer.id());
        var routed = backend.orders().addLine(admin, order.id(), teeM.id(), 1_000);
        var plain = backend.orders().addLine(admin, order.id(), bagOne.id(), 200);
        var noBom = backend.orders().addLine(admin, order.id(), teeL.id(), 50);
        backend.orders().confirm(admin, order.id());
        return new Scenario(order.id(), routed.id(), plain.id(), noBom.id());
    }

    @Test
    void previewDoesNotSaveAndPlanChainsProductionsOnTheLine() {
        var s = scenario();
        var preview = backend.production().previewPlan(admin, s.order(), MONDAY);
        assertEquals(2, preview.items().size());
        assertEquals(Map.of("TEE-L", "No recipe (BOM) for this variant"), preview.skipped());
        assertTrue(backend.production().list(admin).isEmpty(), "preview saves nothing");

        var tee = preview.items().getFirst();
        assertEquals("TEE-M", tee.sku()); assertEquals(1_000, tee.quantity()); assertEquals(2, tee.workingDays());
        assertEquals(MONDAY, tee.start()); assertEquals(MONDAY.plusDays(1), tee.end());
        assertEquals("PR-0001", tee.productionNumber());
        var bag = preview.items().get(1);
        assertNull(bag.samMilli()); assertEquals(ProductionCalendar.DEFAULT_DAYS, bag.workingDays());
        assertEquals(MONDAY.plusDays(2), bag.start()); assertEquals(MONDAY.plusDays(6 + 1), bag.end()); // Wed..Sat, skip Sunday, Mon
        assertEquals("PR-0002", bag.productionNumber());

        var plan = backend.production().planOrder(admin, s.order(), MONDAY);
        assertEquals(List.of("PR-0001", "PR-0002"), plan.items().stream().map(PlannedProduction::productionNumber).toList());
        var created = backend.production().list(admin);
        assertEquals(2, created.size());
        assertEquals(ProductionStatus.PLANNED, created.getFirst().status());
        assertEquals(MONDAY.plusDays(1), created.getFirst().plannedEnd());
        assertFalse(backend.production().materials(admin, created.getFirst().id()).isEmpty(), "BOM snapshot is taken");

        var again = fails(ErrorCode.BUSINESS_RULE, () -> backend.production().planOrder(admin, s.order(), MONDAY));
        assertTrue(again.getMessage().contains("Already planned"));
    }

    @Test
    void onlyConfirmedOrdersArePlannedAndSuggestionsFollowCapacity() {
        var s = scenario();
        var customer = backend.customers().create(admin, "C-2", "Other", null, null);
        var draft = backend.orders().create(admin, "SO-2", customer.id());
        fails(ErrorCode.BUSINESS_RULE, () -> backend.production().planOrder(admin, draft.id(), MONDAY));
        assertEquals(MONDAY.plusDays(1), backend.production().suggestEnd(admin, s.routed(), 1_000, MONDAY));
        backend.production().saveCapacity(admin, new CapacitySettings(24, 540, 6));
        assertEquals(new CapacitySettings(24, 540, 6), backend.production().capacity(admin));
        assertEquals(MONDAY, backend.production().suggestEnd(admin, s.routed(), 1_000, MONDAY), "twice the operators finish in one day");
    }

    @Test
    void boardShowsOrderCustomerProductAndDueDate() {
        var s = scenario();
        backend.fulfillment().scheduleOrder(admin, s.order(), MONDAY.plusDays(14));
        backend.production().planOrder(admin, s.order(), MONDAY);
        var board = backend.production().board(admin);
        assertEquals(2, board.size());
        var first = board.getFirst();
        assertEquals("SO-1", first.orderNumber()); assertEquals("Buyer", first.customer());
        assertEquals("TEE", first.productCode()); assertEquals("M", first.size()); assertEquals("WHITE", first.colour());
        assertEquals(MONDAY.plusDays(14), first.dueDate());
        backend.production().cancel(admin, board.get(1).production().id());
        assertEquals(1, backend.production().board(admin).size(), "cancelled productions leave the board");
    }

    // ------------------------------------------------------------------ automatic fabric allocation

    @Test
    void autoAllocationUsesCustomerFabricFirstThenOldestLots() {
        var started = startedProduction(10); // one company lot of 65 m
        var data = started.order().data();
        var own = backend.warehouses().create(admin, "W-C1", "Customer fabric");
        backend.warehouses().setOwner(admin, own.id(), data.customer());
        var ownLot = backend.inventory().receipt(admin, key(), data.fabric(), own.id(), "C1", "R1", 4_000);
        var other = backend.customers().create(admin, "C-2", "Other", null, null);
        var foreign = backend.warehouses().create(admin, "W-C2", "Other fabric");
        backend.warehouses().setOwner(admin, foreign.id(), other.id());
        backend.inventory().receipt(admin, key(), data.fabric(), foreign.id(), "C2", "R1", 90_000);

        var cut = backend.cutting().create(admin, "CUT-1", started.production(), 10);
        var result = backend.cutting().autoAllocate(admin, cut.id());
        assertTrue(result.shortages().isEmpty());
        assertEquals(List.of(ownLot.id(), started.lot()), result.created().stream().map(a -> a.lotId()).toList());
        assertEquals(List.of(4_000L, 11_000L), result.created().stream().map(a -> a.quantity()).toList());
        assertTrue(backend.cutting().autoAllocate(admin, cut.id()).created().isEmpty(), "nothing more is needed");
    }

    @Test
    void autoAllocationCoversTrimsAddsWasteAllowanceAndSuggestsCompletion() {
        var order = confirmedOrder(10);
        var data = order.data();
        long label = backend.materials().create(admin, "LBL", "Label", MaterialUnit.PIECE).id();
        var bom = backend.boms().createVersion(admin, data.variant(), "V1", List.of(new BomComponentInput(data.fabric(), 1_500), new BomComponentInput(label, 1_000)));
        receiveFabric(data, 100_000, "R1");
        backend.inventory().receipt(admin, key(), label, data.warehouse(), "LBL-LOT", "", 500_000);
        var production = backend.production().create(admin, "PR-1", order.line(), bom.id(), 10, MONDAY, MONDAY.plusDays(5));
        backend.production().start(admin, production.id());
        var cut = backend.cutting().create(admin, "CUT-1", production.id(), 10);
        var allocation = backend.cutting().autoAllocate(admin, cut.id(), 300);
        assertTrue(allocation.shortages().isEmpty());
        assertEquals(List.of(15_450L, 10_000L), allocation.created().stream().map(a -> a.quantity()).toList()); // 15 m + 3 %, 10 labels exactly

        var suggestion = backend.cutting().suggestConsumption(admin, cut.id());
        assertTrue(suggestion.shortages().isEmpty());
        assertEquals(450L, suggestion.inputs().getFirst().wasteQty());
        assertEquals(0L, suggestion.inputs().get(1).wasteQty());
        var completed = backend.cutting().complete(admin, key(), cut.id(), 10, suggestion.inputs());
        assertEquals(10, completed.completedQuantity());
        fails(ErrorCode.INVALID_INPUT, () -> backend.cutting().autoAllocate(admin, cut.id(), 5_000));
    }

    @Test
    void autoAllocationReportsShortage() {
        var order = confirmedOrder(100);
        var data = order.data();
        var bom = backend.boms().createVersion(admin, data.variant(), "V1", List.of(new BomComponentInput(data.fabric(), 1_500)));
        receiveFabric(data, 20_000, "R1");
        var production = backend.production().create(admin, "PR-1", order.line(), bom.id(), 100, MONDAY, MONDAY.plusDays(5));
        backend.production().start(admin, production.id());
        var cut = backend.cutting().create(admin, "CUT-1", production.id(), 100);
        var result = backend.cutting().autoAllocate(admin, cut.id());
        assertEquals(1, result.created().size());
        assertEquals(Map.of(data.fabric(), 130_000L), result.shortages());
    }

    // ------------------------------------------------------------------ permissions

    @Test
    void viewersCannotPlanOrChangeCapacity() {
        var s = scenario();
        var viewer = user("viewer", Role.VIEWER);
        fails(ErrorCode.AUTHORIZATION, () -> backend.production().planOrder(viewer, s.order(), MONDAY));
        fails(ErrorCode.AUTHORIZATION, () -> backend.production().saveCapacity(viewer, new CapacitySettings(5, 480, 5)));
        assertEquals(2, backend.production().previewPlan(viewer, s.order(), MONDAY).items().size());
        assertEquals("PR-0001", backend.numbering().next(viewer, DocumentType.PRODUCTION));
    }
}
