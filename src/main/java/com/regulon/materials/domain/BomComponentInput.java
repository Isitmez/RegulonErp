package com.regulon.materials.domain;

import static com.regulon.masterdata.domain.MasterDataValidation.*;

/** Thousandths of material units required for one whole finished unit. */
public record BomComponentInput(long materialId, long quantityPerUnit) {
    public BomComponentInput {
        id(materialId);
        if (quantityPerUnit <= 0 || quantityPerUnit > 1_000_000_000_000L) invalid("BOM quantity is outside the supported range");
    }
}
