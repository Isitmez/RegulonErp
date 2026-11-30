package com.regulon.cutting.domain;

import java.util.Map;

/** A lay after creating or allocating it, and what is still missing per material (thousandths). */
public record LayResult(CuttingLay lay, Map<Long, Long> shortages) {
    public LayResult { shortages = Map.copyOf(shortages); }
}
