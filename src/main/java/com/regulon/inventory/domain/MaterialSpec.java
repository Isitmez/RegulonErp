package com.regulon.inventory.domain;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import static com.regulon.masterdata.domain.MasterDataValidation.*;

/**
 * Textile detail card of a material. Width is in millimetres, shrinkage in per-mille (1/1000),
 * composition in whole percent that is either empty or totals exactly 100.
 */
public record MaterialSpec(long materialId, MaterialCategory category, FabricConstruction construction, String structure,
                           Integer gsm, Integer widthMm, Integer shrinkLengthPm, Integer shrinkWidthPm,
                           String colorReference, String notes, Map<Fiber, Integer> composition) {
    public MaterialSpec {
        id(materialId);
        if (category == null) invalid("Material category is required");
        structure = optional(structure, "Structure", 80);
        colorReference = optional(colorReference, "Colour reference", 80);
        notes = optional(notes, "Notes", 2000);
        range(gsm, 20, 1500, "Weight (g/m²)");
        range(widthMm, 100, 4000, "Width");
        range(shrinkLengthPm, 0, 300, "Length shrinkage");
        range(shrinkWidthPm, 0, 300, "Width shrinkage");
        if (category != MaterialCategory.FABRIC && (construction != null || gsm != null || widthMm != null))
            invalid("Construction, weight and width apply only to fabrics");
        var copy = new EnumMap<Fiber, Integer>(Fiber.class);
        int total = 0;
        if (composition != null) for (var entry : composition.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null || entry.getValue() < 1 || entry.getValue() > 100)
                invalid("Each fibre needs a percentage from 1 to 100");
            copy.put(entry.getKey(), entry.getValue());
            total += entry.getValue();
        }
        if (!copy.isEmpty() && total != 100) invalid("Fibre composition must total 100% (currently " + total + "%)");
        composition = Collections.unmodifiableMap(copy);
    }

    private static void range(Integer value, int min, int max, String field) {
        if (value != null && (value < min || value > max)) invalid(field + " must be between " + min + " and " + max);
    }
}
