package com.regulon.quality.domain;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * Quality figures for inspections created in a period. {@code firstPassYieldBp} is accepted ÷ decided pieces;
 * {@code pareto} lists defects by frequency, most frequent first.
 */
public record QualityStats(LocalDate from, LocalDate to, int inspections, long inspectedPieces, long acceptedPieces, long rejectedPieces,
                           Integer firstPassYieldBp, int auditsPassed, int auditsFailed, List<DefectCount> pareto,
                           Map<DefectCategory, Long> byCategory, List<ProductQuality> products, List<RecentInspection> recent) {
    public QualityStats {
        pareto = List.copyOf(pareto); byCategory = Map.copyOf(byCategory); products = List.copyOf(products); recent = List.copyOf(recent);
    }

    public long totalDefects() { return pareto.stream().mapToLong(DefectCount::quantity).sum(); }

    /** Inspected and rejected pieces and defects per product. */
    public record ProductQuality(long productId, String code, String name, long inspected, long rejected, long defects) { }

    /** A recent inspection with where it came from and its audit, if one was recorded. */
    public record RecentInspection(QualityInspection inspection, String productionNumber, long productId, String productCode, String productName,
                                   String sku, InspectionAudit audit, long defects) { }
}
