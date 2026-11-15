package com.regulon.products.domain;

import java.util.Locale;
import static com.regulon.masterdata.domain.MasterDataValidation.*;

public record ProductVariant(long id, long productId, String sku, String size, String color) {
    public ProductVariant {
        entityId(id);
        com.regulon.masterdata.domain.MasterDataValidation.id(productId);
        sku = code(sku);
        size = required(required(size, "Size", 40).toUpperCase(Locale.ROOT), "Size", 40);
        color = required(required(color, "Color", 80).toUpperCase(Locale.ROOT), "Color", 80);
    }
}
