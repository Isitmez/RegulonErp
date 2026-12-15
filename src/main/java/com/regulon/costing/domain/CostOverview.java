package com.regulon.costing.domain;

import java.util.List;
import java.util.Map;

/**
 * Plan versus actual for every work order and per customer order. Totals cover rows with a plan; {@code withoutPlan}
 * counts rows whose standard cost is incomplete, {@code readyToPost} rows whose material or labour can be posted.
 */
public record CostOverview(long plannedMinor, long actualMinor, long plannedForProgressMinor, long withoutPlan, long readyToPost,
                           List<CostRow> rows, List<OrderCost> orders) {
    public CostOverview { rows = List.copyOf(rows); orders = List.copyOf(orders); }

    public Integer varianceBp() {
        return plannedForProgressMinor == 0 ? null : (int) Math.round((actualMinor - plannedForProgressMinor) * 10_000.0 / plannedForProgressMinor);
    }

    /** A customer order's work orders added up; plan and revenue are null when any work order lacks them. */
    public record OrderCost(long orderId, String orderNumber, String customer, int productions, Long plannedMinor, long actualMinor,
                            Long plannedForProgressMinor, Long projectedMinor, Long revenueMinor) {
        public Integer varianceBp() {
            return plannedForProgressMinor == null || plannedForProgressMinor == 0 ? null
                    : (int) Math.round((actualMinor - plannedForProgressMinor) * 10_000.0 / plannedForProgressMinor);
        }
        public Integer projectedMarginBp() {
            return projectedMinor == null || revenueMinor == null || revenueMinor == 0 ? null : (int) Math.round((revenueMinor - projectedMinor) * 10_000.0 / revenueMinor);
        }
    }

    /** Result of a bulk recording: how many records were written, and work orders left out with the reason. */
    public record Run(int recorded, Map<String, String> skipped) {
        public Run { skipped = Map.copyOf(skipped); }
    }
}
