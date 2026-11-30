package com.regulon.cutting;

import com.regulon.common.domain.ErrorCode;
import com.regulon.cutting.domain.*;
import com.regulon.inventory.domain.MaterialUnit;
import com.regulon.materials.domain.BomComponentInput;
import com.regulon.orders.domain.OrderStatus;
import com.regulon.production.domain.ProductionStatus;
import com.regulon.security.domain.Role;
import com.regulon.support.BackendTest;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class CuttingLayTest extends BackendTest {

    /** Navy S/M/L of one product: 1.2/1.4/1.6 m jersey, 0.1 m rib and one label per garment; 60/120/60 ordered and planned. */
    private record Scenario(long order, long fabric, long rib, long label, long warehouse, long s, long m, long l) { }

    private Scenario scenario(long fabricStock) {
        long customer = backend.customers().create(admin, "C-1", "Customer One", null, null).id();
        long product = backend.products().create(admin, "TEE", "Tee").id();
        long fabric = backend.materials().create(admin, "JERSEY", "Jersey", MaterialUnit.METER).id();
        long rib = backend.materials().create(admin, "RIB", "Rib", MaterialUnit.METER).id();
        long label = backend.materials().create(admin, "LBL", "Label", MaterialUnit.PIECE).id();
        long warehouse = backend.warehouses().create(admin, "W-1", "Main").id();
        var order = backend.orders().create(admin, "SO-1", customer);
        var sizes = new LinkedHashMap<String, long[]>(); // size -> {fabric per piece, quantity}
        sizes.put("S", new long[]{1_200, 60}); sizes.put("M", new long[]{1_400, 120}); sizes.put("L", new long[]{1_600, 60});
        for (var size : sizes.entrySet()) {
            var variant = backend.products().createVariant(admin, product, "TEE-" + size.getKey(), size.getKey(), "NAVY");
            backend.boms().createVersion(admin, variant.id(), "V1", List.of(new BomComponentInput(fabric, size.getValue()[0]),
                    new BomComponentInput(rib, 100), new BomComponentInput(label, 1_000)));
            backend.orders().addLine(admin, order.id(), variant.id(), size.getValue()[1]);
        }
        backend.orders().confirm(admin, order.id());
        var plan = backend.production().planOrder(admin, order.id(), LocalDate.now());
        if (fabricStock > 0) backend.inventory().receipt(admin, key(), fabric, warehouse, "LOT-J", "R01", fabricStock);
        backend.inventory().receipt(admin, key(), rib, warehouse, "LOT-R", "R01", 30_000);
        backend.inventory().receipt(admin, key(), label, warehouse, "LOT-L", "", 500_000);
        long s = plan.items().get(0).productionId(), m = plan.items().get(1).productionId(), l = plan.items().get(2).productionId();
        return new Scenario(order.id(), fabric, rib, label, warehouse, s, m, l);
    }

    /** S1 M2 L1 × 60 plies on a 5.8 m marker with 2 cm end allowance and 3 % for the rib. */
    private LayInput standardLay(Scenario x) {
        var ratios = new LinkedHashMap<Long, Integer>(); ratios.put(x.s(), 1); ratios.put(x.m(), 2); ratios.put(x.l(), 1);
        return new LayInput(null, 5_800, 60, 20, 300, ratios);
    }

    // ------------------------------------------------------------------ arithmetic

    @Test
    void suggestionCutsTheMostOpenPiecesWithTheShortestMarker() {
        var open = new LinkedHashMap<Long, Long>(); open.put(1L, 60L); open.put(2L, 120L); open.put(3L, 60L);
        var best = LayMath.suggest(open, 100, 8);
        assertEquals(60, best.plies()); assertEquals(240, best.pieces());
        assertEquals(Map.of(1L, 1, 2L, 2, 3L, 1), best.ratios());
        var limited = LayMath.suggest(open, 40, 8); // 40 plies would leave pieces; 30 plies × 2-4-2 cuts all
        assertEquals(30, limited.plies()); assertEquals(240, limited.pieces());
        assertEquals(0, LayMath.suggest(Map.of(1L, 0L), 100, 8).pieces());
        assertEquals(349_200, LayMath.fabricMetres(5_800, 20, 60));
        assertEquals(2_880, LayMath.kilograms(10_000, 1_800, 160)); // 10 m × 1.8 m × 160 g/m²
        assertEquals(10_000, LayMath.metresOfWeight(2_880, 1_800, 160));
    }

    // ------------------------------------------------------------------ creating

    @Test
    void layStartsWorkOrdersCreatesOneBatchPerSizeAndReservesMarkerFabric() {
        var x = scenario(400_000);
        var result = backend.lays().create(admin, standardLay(x));
        var lay = result.lay();
        assertTrue(result.shortages().isEmpty(), result.shortages().toString());
        assertEquals("LAY-0001", lay.layNumber());
        assertEquals(LayStatus.PLANNED, lay.status());
        assertEquals(3, lay.batches().size()); assertEquals(240, lay.pieces()); assertEquals(4, lay.garments());
        assertEquals(List.of(60L, 120L, 60L), lay.batches().stream().map(CuttingLay.Batch::quantity).toList());
        assertEquals(List.of("S", "M", "L"), lay.batches().stream().map(CuttingLay.Batch::size).toList());
        assertEquals("JERSEY", lay.fabric().code());
        // Marker: (5.8 m + 2 cm) × 60 = 349.2 m; recipe 72 + 168 + 96 = 336 m; all of the marker is reserved.
        assertEquals(349_200, lay.plannedFabric()); assertEquals(336_000, lay.recipeFabric()); assertEquals(349_200, lay.allocatedFabric());
        for (long production : List.of(x.s(), x.m(), x.l()))
            assertEquals(ProductionStatus.CUTTING, backend.production().get(admin, production).status());
        assertEquals(OrderStatus.IN_PRODUCTION, backend.orders().get(admin, x.order()).status());
        // Rib: 24 m + 3 %; labels exactly 240.
        assertEquals(24_720, backend.inventory().balance(admin, x.rib(), x.warehouse()).reservedQuantity());
        assertEquals(240_000, backend.inventory().balance(admin, x.label(), x.warehouse()).reservedQuantity());
        assertEquals(3, lay.rolls().size());
        assertEquals("JERSEY", lay.rolls().getFirst().materialCode(), "main fabric first on the ticket");
        assertTrue(backend.lays().worklist(admin).isEmpty(), "every size is now in a batch");
    }

    @Test
    void worklistGroupsOpenSizesWithFabricAndStock() {
        var x = scenario(400_000);
        var groups = backend.lays().worklist(admin);
        assertEquals(1, groups.size());
        var group = groups.getFirst();
        assertEquals("SO-1", group.orderNumber()); assertEquals("NAVY", group.colour()); assertEquals(240, group.open());
        assertEquals("JERSEY", group.fabric().code()); assertEquals(400_000, group.fabricAvailable());
        assertEquals(List.of(1_200L, 1_400L, 1_600L), group.sizes().stream().map(LayGroup.Size::fabricPerPiece).toList());
        var half = new LinkedHashMap<Long, Integer>(); half.put(x.m(), 1);
        backend.lays().create(admin, new LayInput("LAY-M", 1_500, 60, 0, 0, half));
        var after = backend.lays().worklist(admin).getFirst();
        assertEquals(180, after.open());
        assertEquals(60, after.sizes().stream().filter(size -> size.size().equals("M")).findFirst().orElseThrow().open());
    }

    // ------------------------------------------------------------------ completing

    @Test
    void completionPostsEveryBatchAndReturnsRollEndsToStock() {
        var x = scenario(400_000);
        var lay = backend.lays().create(admin, standardLay(x)).lay();
        var done = backend.lays().complete(admin, key(), lay.id(), Map.of(x.fabric(), 5_000L));
        assertEquals(LayStatus.COMPLETED, done.status()); assertNotNull(done.completedAt());
        assertTrue(done.batches().stream().allMatch(b -> b.status() == CuttingStatus.COMPLETED));
        // 349.2 m reserved, 5 m returned: 344.2 m consumed of which 336 m is the recipe.
        assertEquals(344_200, done.grossFabric()); assertEquals(8_200, done.wasteFabric());
        var jersey = backend.inventory().balance(admin, x.fabric(), x.warehouse());
        assertEquals(55_800, jersey.physicalQuantity()); assertEquals(0, jersey.reservedQuantity());
        assertEquals(0, backend.inventory().balance(admin, x.rib(), x.warehouse()).reservedQuantity());
        for (long production : List.of(x.s(), x.m(), x.l()))
            assertEquals(ProductionStatus.SEWING, backend.production().get(admin, production).status());
        var overview = backend.lays().overview(admin);
        assertEquals(240, overview.cutLastWeek()); assertEquals(0, overview.openLays()); assertEquals(0, overview.piecesWaiting());
        assertNotNull(overview.wasteBp());
        assertEquals(1, overview.lays().size());
        fails(ErrorCode.BUSINESS_RULE, () -> backend.lays().complete(admin, key(), lay.id(), Map.of()));
    }

    @Test
    void returningMoreThanTheSurplusChangesNothing() {
        var x = scenario(400_000);
        var lay = backend.lays().create(admin, standardLay(x)).lay();
        fails(ErrorCode.BUSINESS_RULE, () -> backend.lays().complete(admin, key(), lay.id(), Map.of(x.fabric(), 13_201L)));
        var unchanged = backend.lays().get(admin, lay.id());
        assertEquals(LayStatus.PLANNED, unchanged.status());
        assertEquals(349_200, backend.inventory().balance(admin, x.fabric(), x.warehouse()).reservedQuantity());
        assertEquals(LayStatus.COMPLETED, backend.lays().complete(admin, key(), lay.id(), Map.of(x.fabric(), 13_200L)).status());
        assertEquals(336_000, backend.lays().get(admin, lay.id()).grossFabric(), "returning the whole surplus books the recipe only");
    }

    @Test
    void shortFabricIsReportedAndCompletionWaitsForIt() {
        var x = scenario(200_000);
        var result = backend.lays().create(admin, standardLay(x));
        assertEquals(Map.of(x.fabric(), 149_200L), result.shortages());
        fails(ErrorCode.BUSINESS_RULE, () -> backend.lays().complete(admin, key(), result.lay().id(), Map.of()));
        backend.inventory().receipt(admin, key(), x.fabric(), x.warehouse(), "LOT-J2", "R01", 160_000);
        var topped = backend.lays().allocate(admin, result.lay().id());
        assertTrue(topped.shortages().isEmpty());
        assertEquals(349_200, topped.lay().allocatedFabric());
        assertEquals(LayStatus.COMPLETED, backend.lays().complete(admin, key(), result.lay().id(), Map.of()).status());
    }

    // ------------------------------------------------------------------ cancelling and rules

    @Test
    void cancellingReleasesReservationsAndReopensTheSizes() {
        var x = scenario(400_000);
        var lay = backend.lays().create(admin, standardLay(x)).lay();
        assertEquals(LayStatus.CANCELLED, backend.lays().cancel(admin, lay.id()).status());
        assertEquals(0, backend.inventory().balance(admin, x.fabric(), x.warehouse()).reservedQuantity());
        assertEquals(240, backend.lays().worklist(admin).getFirst().open());
        fails(ErrorCode.BUSINESS_RULE, () -> backend.lays().cancel(admin, lay.id()));
    }

    @Test
    void layRulesAreCheckedBeforeAnythingIsWritten() {
        var x = scenario(400_000);
        var tooMany = new LinkedHashMap<Long, Integer>(); tooMany.put(x.s(), 2); tooMany.put(x.m(), 2);
        fails(ErrorCode.BUSINESS_RULE, () -> backend.lays().create(admin, new LayInput(null, 5_000, 60, 0, 0, tooMany))); // S: 120 > 60
        assertEquals(ProductionStatus.PLANNED, backend.production().get(admin, x.s()).status(), "nothing was started");
        assertTrue(backend.cutting().list(admin, x.s()).isEmpty());
        // Another colour of the same product cannot share the lay.
        long white = backend.products().createVariant(admin, backend.products().list(admin).getFirst().id(), "TEE-S-W", "S", "WHITE").id();
        backend.boms().createVersion(admin, white, "V1", List.of(new BomComponentInput(x.fabric(), 1_200)));
        var other = backend.orders().create(admin, "SO-2", backend.customers().list(admin).getFirst().id());
        backend.orders().addLine(admin, other.id(), white, 10);
        backend.orders().confirm(admin, other.id());
        long whiteProduction = backend.production().planOrder(admin, other.id(), LocalDate.now()).items().getFirst().productionId();
        var mixed = new LinkedHashMap<Long, Integer>(); mixed.put(x.s(), 1); mixed.put(whiteProduction, 1);
        fails(ErrorCode.BUSINESS_RULE, () -> backend.lays().create(admin, new LayInput(null, 3_000, 10, 0, 0, mixed)));
        fails(ErrorCode.INVALID_INPUT, () -> new LayInput(null, 50, 10, 0, 0, Map.of(x.s(), 1)));
        fails(ErrorCode.INVALID_INPUT, () -> new LayInput(null, 3_000, 0, 0, 0, Map.of(x.s(), 1)));
        fails(ErrorCode.INVALID_INPUT, () -> new LayInput(null, 3_000, 10, 0, 0, Map.of()));
        var viewer = user("viewer", Role.VIEWER);
        fails(ErrorCode.AUTHORIZATION, () -> backend.lays().create(viewer, standardLay(x)));
        assertFalse(backend.lays().overview(viewer).worklist().isEmpty(), "viewers can read the cutting room");
    }
}
