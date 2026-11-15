package com.regulon.production.domain;

import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;

/** Reconciles stage totals without treating sewing rejects as valid finished units. */
public record ProductionWip(long plannedQuantity, long cutCompleted, long sewingReceived,
                            long sewingCompleted, long sewingRejected, long qualityDecided, boolean cancelled) {
    public ProductionWip(long plannedQuantity, long cutCompleted, long sewingReceived,
                         long sewingCompleted, long sewingRejected) {
        this(plannedQuantity,cutCompleted,sewingReceived,sewingCompleted,sewingRejected,0);
    }
    public ProductionWip(long plannedQuantity,long cutCompleted,long sewingReceived,
                         long sewingCompleted,long sewingRejected,long qualityDecided) {
        this(plannedQuantity,cutCompleted,sewingReceived,sewingCompleted,sewingRejected,qualityDecided,false);
    }
    public ProductionWip {
        if (plannedQuantity < 0 || cutCompleted < 0 || sewingReceived < 0 || sewingCompleted < 0 || sewingRejected < 0
                || cutCompleted > plannedQuantity || sewingReceived > cutCompleted
                || sewingCompleted > sewingReceived || sewingRejected > sewingReceived - sewingCompleted
                || qualityDecided < 0 || qualityDecided > sewingCompleted) {
            throw new RegulonException(ErrorCode.BUSINESS_RULE, "Production stage quantities are inconsistent");
        }
    }

    public long cuttingPending() { return cancelled?0:plannedQuantity - cutCompleted; }
    public long awaitingSewing() { return cutCompleted - sewingReceived; }
    public long sewingPending() { return sewingReceived - sewingCompleted - sewingRejected; }
    public long qualityPending() { return sewingCompleted-qualityDecided; }
}
