package com.regulon.quality.domain;

import java.util.List;

/** Result of recording an inspection: the updated inspection, its audit (if any) and all defects logged on it. */
public record InspectionOutcome(QualityInspection inspection, InspectionAudit audit, List<DefectCount> defects) {
    public InspectionOutcome { defects = List.copyOf(defects); }
}
