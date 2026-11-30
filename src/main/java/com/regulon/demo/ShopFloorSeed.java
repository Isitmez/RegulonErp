package com.regulon.demo;

import com.regulon.Backend;
import com.regulon.cutting.domain.LayInput;
import com.regulon.security.domain.Session;
import com.regulon.sewing.domain.SewingLine;
import com.regulon.sewing.domain.SewingOutputInput;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Shop floor of the demo: two sewing lines, a completed and a planned cutting lay for the Nordwear tees, four days of
 * sewing output, minimum stock levels, a posted stock count and the planned and final actual costs.
 */
final class ShopFloorSeed {
    private final Backend backend;
    private final Session admin;

    private ShopFloorSeed(Backend backend, Session admin) { this.backend = backend; this.admin = admin; }

    static void seed(Backend backend, Session admin, TextileCatalogSeed.Catalog catalog, long warehouseId) {
        new ShopFloorSeed(backend, admin).run(catalog, warehouseId);
    }

    private void run(TextileCatalogSeed.Catalog c, long warehouseId) {
        // Two small lines sized to the demo's orders (planning keeps its own capacity setting).
        var first = backend.sewing().lines(admin).getFirst();
        var lines = backend.sewing().saveLines(admin, List.of(new SewingLine(first.id(), "LINE-1", "Line 1 · T-shirts", 2, 480, true),
                new SewingLine(0, "LINE-2", "Line 2 · Knit tops", 2, 480, true)));
        long second = lines.stream().filter(l -> l.code().equals("LINE-2")).findFirst().orElseThrow().id();

        // Nordwear navy tees: M and L cut together on one marker (cut, roll ends returned); XL planned on a second lay.
        var worklist = backend.lays().worklist(admin);
        var tees = worklist.stream().filter(g -> g.orderNumber().equals("DEMO-SO-NORD-01")).findFirst().orElseThrow();
        var bySize = new HashMap<String, Long>();
        for (var size : tees.sizes()) bySize.put(size.size(), size.productionId());
        var together = new LinkedHashMap<Long, Integer>(); together.put(bySize.get("M"), 1); together.put(bySize.get("L"), 1);
        var cut = backend.lays().create(admin, new LayInput(null, 2_840, 150, 20, 300, together));
        if (cut.shortages().isEmpty()) backend.lays().complete(admin, "DEMO-LAY-1", cut.lay().id(), Map.of(cut.lay().fabric().materialId(), 2_500L));
        backend.lays().create(admin, new LayInput(null, 3_140, 75, 20, 300, Map.of(bySize.get("XL"), 2)));
        var received = backend.sewing().receiveAll(admin, first.id(), List.of());

        // Black sweatshirts: S–XL on one marker, cut; S and M go to line 2, L and XL still wait for sewing.
        var sweats = worklist.stream().filter(g -> g.colour().equalsIgnoreCase("BLACK") && g.productCode().contains("SWEAT")).findFirst().orElseThrow();
        var sweatRatio = new LinkedHashMap<Long, Integer>(); var sweatSize = new HashMap<String, Long>();
        for (var size : sweats.sizes()) { sweatRatio.put(size.productionId(), 1); sweatSize.put(size.size(), size.productionId()); }
        var sweatLay = backend.lays().create(admin, new LayInput(null, 7_250, 40, 20, 300, sweatRatio));
        if (sweatLay.shortages().isEmpty()) backend.lays().complete(admin, "DEMO-LAY-3", sweatLay.lay().id(), Map.of());
        var toLine = sweatLay.lay().batches().stream().filter(b -> b.size().equals("S") || b.size().equals("M")).map(b -> b.cuttingId()).toList();
        var sweatRecords = backend.sewing().receiveAll(admin, second, toLine);

        // Four days of output; the large tees move to line 2.
        long medium = received.stream().filter(r -> r.productionOrderId() == bySize.get("M")).findFirst().orElseThrow().id();
        long large = received.stream().filter(r -> r.productionOrderId() == bySize.get("L")).findFirst().orElseThrow().id();
        long sweatS = sweatRecords.stream().filter(r -> r.productionOrderId() == sweatSize.get("S")).findFirst().orElseThrow().id();
        long sweatM = sweatRecords.stream().filter(r -> r.productionOrderId() == sweatSize.get("M")).findFirst().orElseThrow().id();
        backend.sewing().assign(admin, large, second);
        var today = LocalDate.now();
        output(today.minusDays(3), new SewingOutputInput(medium, 25, 0, null), new SewingOutputInput(large, 20, 0, null));
        output(today.minusDays(2), new SewingOutputInput(medium, 25, 0, null), new SewingOutputInput(large, 25, 0, null), new SewingOutputInput(sweatS, 20, 0, null));
        output(today.minusDays(1), new SewingOutputInput(medium, 25, 2, "Open seam"), new SewingOutputInput(large, 26, 0, null),
                new SewingOutputInput(sweatS, 15, 0, null), new SewingOutputInput(sweatM, 18, 1, "Puckered seam"));
        output(today, new SewingOutputInput(medium, 70, 0, null), new SewingOutputInput(large, 48, 1, "Skipped stitch"), new SewingOutputInput(sweatS, 5, 0, null),
                new SewingOutputInput(sweatM, 20, 0, null));

        // Minimum stock for trims and fabrics; three are below it.
        backend.stockControl().saveLevels(admin, Map.of(c.neckLabel(), 2_500_000L, c.careLabel(), 2_000_000L, c.polybag(), 1_500_000L,
                c.buttons(), 5_000_000L, c.rib(), 130_000L, c.pique(), 300_000L, c.fleece(), 250_000L));

        // Month-end count of the main warehouse: 12 neck labels missing, a rib roll 1.8 m longer than booked.
        var count = backend.stockControl().startCount(admin, warehouseId, "Month-end count");
        var counted = new LinkedHashMap<Long, Long>();
        for (var line : count.lines()) {
            long value = line.expected();
            if (line.materialId() == c.neckLabel()) value -= 12_000;
            if (line.materialId() == c.rib() && line.expected() > 0) value += 1_800;
            counted.put(line.lotId(), value);
        }
        backend.stockControl().saveCounts(admin, count.id(), counted);
        backend.stockControl().postCount(admin, count.id());

        // Costs: plans for every work order with known material costs, and the actual costs that are final.
        backend.costing().recordPlannedCosts(admin);
        backend.costing().postActualCosts(admin);
    }

    private void output(LocalDate day, SewingOutputInput... rows) {
        backend.sewing().recordOutputs(admin, "DEMO-OUTPUT-" + day, day, new ArrayList<>(List.of(rows)));
    }
}
