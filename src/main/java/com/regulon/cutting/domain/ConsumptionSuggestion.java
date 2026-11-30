package com.regulon.cutting.domain;

import java.util.List;
import java.util.Map;

/** Pre-filled cutting completion inputs, and materials whose allocation is still below the recipe (thousandths). */
public record ConsumptionSuggestion(List<CuttingConsumptionInput> inputs, Map<Long, Long> shortages) {
    public ConsumptionSuggestion { inputs = List.copyOf(inputs); shortages = Map.copyOf(shortages); }
}
