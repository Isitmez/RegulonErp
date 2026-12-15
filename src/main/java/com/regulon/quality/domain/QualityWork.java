package com.regulon.quality.domain;

import java.util.List;

/** Open quality work: sewn pieces waiting for an inspection, and inspections waiting for a decision. */
public record QualityWork(List<ToInspect> toInspect, List<OpenInspection> open) {
    public QualityWork { toInspect = List.copyOf(toInspect); open = List.copyOf(open); }

    public record ToInspect(long sewingRecordId, String sewingNumber, long productionId, String productionNumber, long productId,
                            String productCode, String productName, String sku, String size, String colour, long pieces) { }

    public record OpenInspection(QualityInspection inspection, String productionNumber, long productId, String productCode, String productName,
                                 String sku, String size, String colour) { }
}
