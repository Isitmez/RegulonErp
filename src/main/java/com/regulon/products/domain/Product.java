package com.regulon.products.domain;

import static com.regulon.masterdata.domain.MasterDataValidation.*;

/** Identifier zero represents a validated draft; persisted records have positive identifiers. */
public record Product(long id, String code, String name) {
    public Product {
        entityId(id);
        code = com.regulon.masterdata.domain.MasterDataValidation.code(code);
        name = required(name, "Name", 200);
    }
}

