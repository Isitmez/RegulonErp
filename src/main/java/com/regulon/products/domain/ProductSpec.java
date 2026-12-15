package com.regulon.products.domain;

import static com.regulon.masterdata.domain.MasterDataValidation.*;

/** Technical card of a product: garment attributes, main fabric and size set. */
public record ProductSpec(long productId, GarmentType garmentType, TargetGroup targetGroup, Fit fit, Neckline neckline,
                          Sleeve sleeve, Long mainFabricId, Long sizeSetId, String season, String description, String care) {
    public ProductSpec {
        id(productId);
        if (garmentType == null) invalid("Garment type is required");
        if (targetGroup == null) invalid("Target group is required");
        if (mainFabricId != null) id(mainFabricId);
        if (sizeSetId != null) id(sizeSetId);
        season = optional(season, "Season", 100);
        description = optional(description, "Description", 2000);
        care = optional(care, "Care instructions", 1000);
    }
}
