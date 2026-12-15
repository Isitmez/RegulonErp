package com.regulon.inventory;

import com.regulon.common.domain.ErrorCode;
import com.regulon.inventory.domain.InventoryOverview;
import com.regulon.inventory.domain.MaterialUnit;
import com.regulon.inventory.domain.StockCount;
import com.regulon.materials.domain.BomComponentInput;
import com.regulon.security.domain.Role;
import com.regulon.support.BackendTest;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class StockControlTest extends BackendTest {

    private InventoryOverview.MaterialStock row(InventoryOverview overview, long material) {
        return overview.materials().stream().filter(m -> m.materialId() == material).findFirst().orElseThrow();
    }

    // ------------------------------------------------------------------ overview

    @Test
    void overviewValuesCompanyStockAndFlagsWhatIsShortOrLow() {
        var data = masterData();
        long label = backend.materials().create(admin, "LBL", "Label", MaterialUnit.PIECE).id();
        backend.pricing().setMaterialCost(admin, data.fabric(), 1_000);
        backend.pricing().setMaterialCost(admin, label, 50);
        backend.inventory().receipt(admin, key(), data.fabric(), data.warehouse(), "LOT-1", "R01", 100_000);
        backend.inventory().receipt(admin, key(), label, data.warehouse(), "LOT-L", "", 500_000);
        long other = backend.customers().create(admin, "C-2", "Brand Two", null, null).id();
        long store = backend.warehouses().create(admin, "C2-FABRIC", "Brand Two fabric").id();
        backend.warehouses().setOwner(admin, store, other);
        backend.inventory().receipt(admin, key(), data.fabric(), store, "C2-LOT", "R01", 30_000);
        // 100 shirts × 1.5 m planned: 150 m needed, 100 m in company stock.
        var order = backend.orders().create(admin, "SO-1", data.customer());
        backend.orders().addLine(admin, order.id(), data.variant(), 100);
        backend.boms().createVersion(admin, data.variant(), "V1", List.of(new BomComponentInput(data.fabric(), 1_500)));
        backend.orders().confirm(admin, order.id());
        backend.production().planOrder(admin, order.id(), LocalDate.now());
        backend.stockControl().saveLevels(admin, Map.of(label, 1_000_000L));

        var overview = backend.stockControl().overview(admin);
        var fabric = row(overview, data.fabric());
        assertEquals(100_000, fabric.onHand()); assertEquals(100_000, fabric.available()); assertEquals(30_000, fabric.customerOwned());
        assertEquals(150_000, fabric.needed()); assertEquals(InventoryOverview.State.SHORT, fabric.state());
        assertEquals(100_000L, fabric.valueMinor(), "100 m × 10.00 TRY; customer fabric is not valued");
        assertEquals(2, fabric.lots());
        var labels = row(overview, label);
        assertEquals(InventoryOverview.State.LOW, labels.state()); assertEquals(1_000_000L, labels.minimum());
        assertEquals(125_000, overview.valueMinor()); assertEquals(1, overview.belowMinimum()); assertEquals(1, overview.shortForProduction());
        assertEquals(InventoryOverview.State.SHORT, overview.materials().getFirst().state(), "worst first");
        backend.stockControl().saveLevels(admin, java.util.Collections.singletonMap(label, null));
        assertEquals(InventoryOverview.State.OK, row(backend.stockControl().overview(admin), label).state());
        fails(ErrorCode.INVALID_INPUT, () -> backend.stockControl().saveLevels(admin, Map.of(label, 1_500L)));
    }

    @Test
    void lotsAreListedOldestFirstAndMovementsShowTheirSource() {
        var data = masterData();
        backend.inventory().receipt(admin, key(), data.fabric(), data.warehouse(), "LOT-1", "R01", 40_000);
        backend.inventory().receipt(admin, key(), data.fabric(), data.warehouse(), "LOT-1", "R02", 60_000);
        var lots = backend.stockControl().lots(admin, data.fabric());
        assertEquals(List.of("R01", "R02"), lots.stream().map(l -> l.rollCode()).toList());
        assertEquals(0, lots.getFirst().ageDays()); assertNull(lots.getFirst().owner());
        var movements = backend.stockControl().movements(admin, data.fabric(), 50);
        assertEquals(2, movements.size()); assertEquals("R02", movements.getFirst().rollCode(), "newest first");
        assertEquals("Receipt", movements.getFirst().source()); assertEquals(60_000, movements.getFirst().physicalDelta());
        assertEquals("admin", movements.getFirst().actor());
    }

    // ------------------------------------------------------------------ counts

    @Test
    void countPostsTheDifferencesAsAdjustments() {
        var data = masterData();
        backend.pricing().setMaterialCost(admin, data.fabric(), 1_000);
        long a = backend.inventory().receipt(admin, key(), data.fabric(), data.warehouse(), "LOT-1", "R01", 100_000).id();
        long b = backend.inventory().receipt(admin, key(), data.fabric(), data.warehouse(), "LOT-1", "R02", 50_000).id();
        var count = backend.stockControl().startCount(admin, data.warehouse(), "Year-end count");
        assertEquals("CNT-0001", count.countNumber()); assertEquals(StockCount.Status.DRAFT, count.status());
        assertEquals(List.of(100_000L, 50_000L), count.lines().stream().map(StockCount.Line::expected).toList());
        count = backend.stockControl().saveCounts(admin, count.id(), Map.of(a, 98_500L, b, 52_000L));
        assertEquals(2, count.countedLines()); assertEquals(2, count.differences());
        assertEquals(-1_500 + 2_000, count.differenceValueMinor(), "−1.5 m and +2 m at 10.00 TRY");
        var posted = backend.stockControl().postCount(admin, count.id());
        assertEquals(StockCount.Status.POSTED, posted.status()); assertNotNull(posted.postedAt());
        assertEquals(98_500, backend.inventory().getLot(admin, a).physicalQuantity());
        assertEquals(52_000, backend.inventory().getLot(admin, b).physicalQuantity());
        var movements = backend.stockControl().movements(admin, data.fabric(), 10);
        assertTrue(movements.stream().filter(m -> m.source().equals("Stock count")).count() == 2);
        assertTrue(movements.stream().anyMatch(m -> m.source().equals("Stock count") && m.physicalDelta() == -1_500));
        long countId = count.id();
        fails(ErrorCode.BUSINESS_RULE, () -> backend.stockControl().postCount(admin, countId));
        assertEquals(1, backend.stockControl().counts(admin).size());
        assertNotNull(backend.stockControl().startCount(admin, data.warehouse(), null), "a new count can start after posting");
    }

    @Test
    void stockThatMovedOrIsReservedCannotBeCountedAway() {
        var data = masterData();
        long a = backend.inventory().receipt(admin, key(), data.fabric(), data.warehouse(), "LOT-1", "R01", 100_000).id();
        var count = backend.stockControl().startCount(admin, data.warehouse(), null);
        backend.inventory().consume(admin, key(), a, 10_000);
        backend.stockControl().saveCounts(admin, count.id(), Map.of(a, 80_000L));
        var moved = count;
        assertTrue(backend.stockControl().count(admin, count.id()).lines().getFirst().moved());
        fails(ErrorCode.BUSINESS_RULE, () -> backend.stockControl().postCount(admin, moved.id()));
        assertEquals(90_000, backend.inventory().getLot(admin, a).physicalQuantity());
        assertEquals(StockCount.Status.CANCELLED, backend.stockControl().cancelCount(admin, count.id()).status());

        backend.inventory().reserve(admin, key(), "TEST", a, 60_000);
        var second = backend.stockControl().startCount(admin, data.warehouse(), null);
        backend.stockControl().saveCounts(admin, second.id(), Map.of(a, 50_000L));
        fails(ErrorCode.BUSINESS_RULE, () -> backend.stockControl().postCount(admin, second.id()));
        assertEquals(90_000, backend.inventory().getLot(admin, a).physicalQuantity());
        assertEquals(StockCount.Status.DRAFT, backend.stockControl().count(admin, second.id()).status());
    }

    @Test
    void countRules() {
        var data = masterData();
        fails(ErrorCode.BUSINESS_RULE, () -> backend.stockControl().startCount(admin, data.warehouse(), null)); // empty warehouse
        long label = backend.materials().create(admin, "LBL", "Label", MaterialUnit.PIECE).id();
        long lot = backend.inventory().receipt(admin, key(), label, data.warehouse(), "LOT-L", "", 10_000).id();
        long otherWarehouse = backend.warehouses().create(admin, "W-2", "Second").id();
        long elsewhere = backend.inventory().receipt(admin, key(), data.fabric(), otherWarehouse, "LOT-X", "R01", 5_000).id();
        var count = backend.stockControl().startCount(admin, data.warehouse(), null);
        fails(ErrorCode.BUSINESS_RULE, () -> backend.stockControl().startCount(admin, data.warehouse(), null));
        fails(ErrorCode.BUSINESS_RULE, () -> backend.stockControl().postCount(admin, count.id())); // nothing counted
        fails(ErrorCode.BUSINESS_RULE, () -> backend.stockControl().saveCounts(admin, count.id(), Map.of(elsewhere, 1_000L)));
        fails(ErrorCode.INVALID_INPUT, () -> backend.stockControl().saveCounts(admin, count.id(), Map.of(lot, 1_500L)));
        var cleared = new HashMap<Long, Long>(); cleared.put(lot, null);
        assertEquals(0, backend.stockControl().saveCounts(admin, count.id(), cleared).countedLines());
        var viewer = user("viewer", Role.VIEWER);
        fails(ErrorCode.AUTHORIZATION, () -> backend.stockControl().startCount(viewer, otherWarehouse, null));
        fails(ErrorCode.AUTHORIZATION, () -> backend.stockControl().saveLevels(viewer, Map.of(label, 1_000L)));
        assertFalse(backend.stockControl().overview(viewer).materials().isEmpty());
    }
}
