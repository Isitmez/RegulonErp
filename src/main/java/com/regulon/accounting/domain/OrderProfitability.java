package com.regulon.accounting.domain;

/**
 * Combines customer order sales pricing with production cost summaries.
 * Profit figures compare net sales (excluding VAT) against estimated and recorded actual production costs.
 */
public record OrderProfitability(
        long orderId,
        int totalLineCount,
        int pricedLineCount,
        long grossSalesMinor,
        long discountMinor,
        long netSalesMinor,
        long vatMinor,
        long totalSalesMinor,
        long productionCount,
        long estimatedProductionCount,
        long materialCostedProductionCount,
        long estimatedCostMinor,
        long actualCostMinor,
        long estimatedProfitMinor,
        long actualProfitMinor,
        int actualMarginBp,
        boolean invoiceIssued,
        String invoiceNumber,
        String currency) {

    public boolean fullyPriced() {
        return totalLineCount > 0 && pricedLineCount == totalLineCount;
    }

    public boolean actualCostRecorded() {
        return materialCostedProductionCount > 0 || actualCostMinor > 0;
    }
}
