package com.regulon.reporting.domain;

import com.regulon.production.domain.ProductionStatus;

public record ProductionOverview(long productionOrderId,String productionNumber,ProductionStatus status,
                                 long plannedQuantity,long cutCompleted,long sewingReceived,long sewingCompleted,
                                 long sewingRejected,long qualityInspected,long qualityAccepted,long qualityRejected,
                                 long qualityPending,long approvedQuantity,long shippedQuantity) {
    public long finishedAvailableQuantity(){return approvedQuantity-shippedQuantity;}
    public long cuttingPending(){return status==ProductionStatus.CANCELLED?0:plannedQuantity-cutCompleted;}
    public long awaitingSewing(){return cutCompleted-sewingReceived;}
    public long sewingPending(){return sewingReceived-sewingCompleted-sewingRejected;}
}
