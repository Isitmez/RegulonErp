package com.regulon.cutting.domain;

import java.util.List;
import java.util.Map;

/** Allocations made by automatic fabric allocation, and the quantity still missing per material (thousandths). */
public record AutoAllocation(List<CuttingAllocation> created, Map<Long, Long> shortages) {
    public AutoAllocation { created = List.copyOf(created); shortages = Map.copyOf(shortages); }
}
