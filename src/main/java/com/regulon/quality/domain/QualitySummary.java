package com.regulon.quality.domain;

import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;

/** Sewing rejects are excluded: only valid sewn pieces can enter quality inspections. */
public record QualitySummary(long productionOrderId, long sewingCompleted, long inspectedQuantity,
                             long acceptedQuantity, long rejectedQuantity) {
    public QualitySummary {
        if (sewingCompleted < 0 || inspectedQuantity < 0 || acceptedQuantity < 0 || rejectedQuantity < 0
                || inspectedQuantity > sewingCompleted || acceptedQuantity > inspectedQuantity
                || rejectedQuantity > inspectedQuantity - acceptedQuantity) {
            throw new RegulonException(ErrorCode.BUSINESS_RULE, "Quality quantities are inconsistent");
        }
    }
    public long unallocatedQuantity() { return sewingCompleted - inspectedQuantity; }
    public long inspectionPendingQuantity() { return inspectedQuantity - acceptedQuantity - rejectedQuantity; }
    public long pendingQuantity() { return sewingCompleted - acceptedQuantity - rejectedQuantity; }
    public boolean complete() { return pendingQuantity() == 0; }
}
