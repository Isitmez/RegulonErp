package com.regulon.inventory.domain;

import java.util.List;

/**
 * A stock count (sayım) of one warehouse. Lines snapshot the lots' physical quantity when the count started
 * ({@code expected}); {@code counted} is null until entered; {@code current} is the live quantity, which differs from
 * expected when stock moved during the count.
 */
public record StockCount(long id, String countNumber, long warehouseId, String warehouse, Status status, String note, String createdAt,
                         String postedAt, List<Line> lines) {
    public StockCount { lines = List.copyOf(lines); }

    public enum Status { DRAFT, POSTED, CANCELLED }

    public record Line(long lotId, long materialId, String materialCode, String materialName, MaterialUnit unit, String lotCode, String rollCode,
                       long expected, Long counted, long current, long reserved, Long unitCostMinor) {
        public boolean isCounted() { return counted != null; }
        /** Counted minus expected, 0 while not counted. */
        public long difference() { return counted == null ? 0 : counted - expected; }
        public boolean moved() { return current != expected; }
    }

    public long countedLines() { return lines.stream().filter(Line::isCounted).count(); }
    public long differences() { return lines.stream().filter(l -> l.difference() != 0).count(); }

    /** Value of the differences at the materials' unit costs (TRY minor units; lines without a cost count as zero). */
    public long differenceValueMinor() {
        long total = 0;
        for (var line : lines) if (line.difference() != 0 && line.unitCostMinor() != null)
            total += com.regulon.costing.domain.MinorMoney.materialCost(Math.abs(line.difference()), line.unitCostMinor()) * Long.signum(line.difference());
        return total;
    }
}
