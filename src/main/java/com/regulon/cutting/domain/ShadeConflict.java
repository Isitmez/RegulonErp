package com.regulon.cutting.domain;

import java.util.List;

/** A lot whose shade differs from what the same customer order already cuts for that material. */
public record ShadeConflict(long materialId, String materialCode, String requestedShade, List<String> usedShades) {
    public ShadeConflict { usedShades = List.copyOf(usedShades); }
}
