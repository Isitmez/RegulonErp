package com.regulon.costing.domain;

/**
 * Plan versus actual of one work order, in TRY minor units.
 *
 * <p>Plan: the recorded estimate, or the standard cost (recipe × current material costs + labour from standard
 * minutes) when none is recorded; null when a material has no cost. Actual so far: posted material cost or the current
 * value of what cutting consumed, posted labour or labour for the pieces sewn, and other recorded operation and
 * subcontract costs. {@code plannedForProgressMinor} is what the plan allows for the work done so far (material for
 * the pieces cut, labour for the pieces sewn); the variance compares actual with it, not with the whole plan.
 */
public record CostRow(long productionId, String productionNumber, String status, long orderId, String orderNumber, String customer,
                      String productCode, String productName, String sku, String size, String colour, long quantity, long cut, long sewn,
                      Long plannedMaterialMinor, long plannedLabourMinor, boolean estimateRecorded,
                      long actualMaterialMinor, boolean materialPosted, boolean materialComplete, long actualLabourMinor, boolean labourPosted,
                      long otherMinor, Long plannedForProgressMinor, Long revenueMinor) {

    public Long plannedMinor() { return plannedMaterialMinor == null ? null : MinorMoney.add(plannedMaterialMinor, plannedLabourMinor); }
    public long actualMinor() { return MinorMoney.add(MinorMoney.add(actualMaterialMinor, actualLabourMinor), otherMinor); }

    public Long varianceMinor() { return plannedForProgressMinor == null ? null : actualMinor() - plannedForProgressMinor; }

    /** Variance as a share of the plan for the work done, basis points; null before any work or without a plan. */
    public Integer varianceBp() {
        return plannedForProgressMinor == null || plannedForProgressMinor == 0 ? null : (int) Math.round(varianceMinor() * 10_000.0 / plannedForProgressMinor);
    }

    /** Estimate at completion: actual so far plus the plan for the work still to do. */
    public Long projectedMinor() {
        return plannedMinor() == null || plannedForProgressMinor == null ? null : actualMinor() + Math.max(0, plannedMinor() - plannedForProgressMinor);
    }

    public Integer plannedMarginBp() { return margin(plannedMinor()); }
    public Integer projectedMarginBp() { return margin(projectedMinor()); }

    /** Planned cost per garment (whole plan ÷ quantity). */
    public Long plannedPerPieceMinor() { return plannedMinor() == null || quantity == 0 ? null : Math.round(plannedMinor() / (double) quantity); }

    /** Projected cost per garment (estimate at completion ÷ quantity). */
    public Long projectedPerPieceMinor() { return projectedMinor() == null || quantity == 0 ? null : Math.round(projectedMinor() / (double) quantity); }

    /** All cutting is done and the material cost is not posted yet. */
    public boolean readyForMaterial() { return !materialPosted && cut == quantity && quantity > 0; }

    /** All sewing is done and the labour is not posted yet. */
    public boolean readyForLabour() { return !labourPosted && sewn == quantity && quantity > 0 && actualLabourMinor > 0; }

    private Integer margin(Long cost) {
        if (cost == null || revenueMinor == null || revenueMinor == 0) return null;
        return (int) Math.round((revenueMinor - cost) * 10_000.0 / revenueMinor);
    }
}
