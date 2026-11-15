package com.regulon.costing.domain;

public record ProductionCostSummary(long productionOrderId,boolean estimateRecorded,boolean materialCostsRecorded,
                                    long estimatedMaterialMinor,long estimatedOperationMinor,
                                    long actualMaterialMinor,long actualOperationMinor,long operationEntryCount,
                                    String currency) {
    public long estimatedTotalMinor() { return MinorMoney.add(estimatedMaterialMinor,estimatedOperationMinor); }
    public long actualTotalMinor() { return MinorMoney.add(actualMaterialMinor,actualOperationMinor); }
}
