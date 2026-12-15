package com.regulon.demo;

import com.regulon.Backend;
import com.regulon.numbering.DocumentType;
import com.regulon.production.domain.ProductionStatus;
import com.regulon.quality.domain.AqlLevel;
import com.regulon.security.domain.Session;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/** Defects and AQL audits for the demo inspections, and an open inspection waiting for its decision. */
final class QualitySeed {
    private final Backend backend;
    private final Session admin;
    private final Map<String, Long> defects = new HashMap<>();

    private QualitySeed(Backend backend, Session admin) {
        this.backend = backend; this.admin = admin;
        for (var type : backend.quality().catalogue(admin, true)) defects.put(type.code(), type.id());
    }

    static void seed(Backend backend, Session admin, long mediumInspection, long largeInspection, long warehouseId) {
        new QualitySeed(backend, admin).run(mediumInspection, largeInspection, warehouseId);
    }

    private void run(long medium, long large, long warehouse) {
        // The original demo inspections: the AQL sample (M passes with 50 pieces, L fails with 32), then the defects
        // behind the pieces rejected after sorting.
        backend.quality().recordInspection(admin, "DEMO-QC-AUDIT-M", medium, 0, 0, found("SEW-BROKEN", 2, "FIN-THREADS", 3), AqlLevel.AQL_2_5, AqlLevel.AQL_4_0);
        backend.quality().recordInspection(admin, "DEMO-QC-SORT-M", medium, 0, 0, found("FAB-HOLE", 3, "SEW-BROKEN", 2, "FAB-STAIN", 2, "SEW-PUCKER", 2, "FIN-THREADS", 3), null, null);
        backend.quality().recordInspection(admin, "DEMO-QC-AUDIT-L", large, 0, 0, found("FAB-HOLE", 2, "SEW-SKIP", 1), AqlLevel.AQL_2_5, AqlLevel.AQL_4_0);
        backend.quality().recordInspection(admin, "DEMO-QC-SORT-L", large, 0, 0, found("FAB-HOLE", 2, "SEW-SKIP", 2, "SEW-BROKEN", 2, "FIN-PRESS", 3, "MEA-OUT", 1), null, null);

        // Nordwear tees: finish sewing, inspect the first 100 pieces with an AQL audit and leave the decision open.
        var item = backend.production().board(admin).stream().filter(b -> b.production().status() == ProductionStatus.SEWING).findFirst();
        if (item.isEmpty()) return;
        long production = item.get().production().id();
        var record = backend.sewing().list(admin, production).getFirst();
        if (record.pendingQuantity() > 0) backend.sewing().recordOutputs(admin, "DEMO-NORD-SEW-2", java.time.LocalDate.now().minusDays(4),
                java.util.List.of(new com.regulon.sewing.domain.SewingOutputInput(record.id(), record.pendingQuantity(), 0, null)));
        var inspection = backend.quality().createInspection(admin, backend.numbering().next(admin, DocumentType.INSPECTION), record.id(), warehouse, 100);
        backend.quality().recordInspection(admin, "DEMO-NORD-QC-AUDIT", inspection.id(), 0, 0,
                found("SEW-UNEVEN", 1, "FIN-THREADS", 1, "SEW-BROKEN", 1), AqlLevel.AQL_2_5, AqlLevel.AQL_4_0);
    }

    private Map<Long, Long> found(Object... codeAndCount) {
        var result = new LinkedHashMap<Long, Long>();
        for (int i = 0; i < codeAndCount.length; i += 2) result.put(defects.get((String) codeAndCount[i]), ((Integer) codeAndCount[i + 1]).longValue());
        return result;
    }
}
