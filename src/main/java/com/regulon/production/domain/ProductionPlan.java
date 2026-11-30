package com.regulon.production.domain;

import java.util.List;
import java.util.Map;

/** Productions planned for an order, chained back to back on the sewing line, and lines left out with the reason. */
public record ProductionPlan(long orderId, List<PlannedProduction> items, Map<String, String> skipped) {
    public ProductionPlan { items = List.copyOf(items); skipped = Map.copyOf(skipped); }
}
