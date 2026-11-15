package com.regulon.costing.domain;

public record OrderCostSummary(long orderId,long productionCount,long estimatedProductionCount,
                               long materialCostedProductionCount,long estimatedMaterialMinor,
                               long estimatedOperationMinor,long actualMaterialMinor,long actualOperationMinor,
                               long operationEntryCount,String currency) {
    public long estimatedTotalMinor() { return MinorMoney.add(estimatedMaterialMinor,estimatedOperationMinor); }
    public long actualTotalMinor() { return MinorMoney.add(actualMaterialMinor,actualOperationMinor); }
}
