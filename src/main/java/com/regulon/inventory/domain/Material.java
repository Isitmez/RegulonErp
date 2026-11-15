package com.regulon.inventory.domain;

import static com.regulon.masterdata.domain.MasterDataValidation.*;

/** Identifier zero represents a validated draft; persisted records have positive identifiers. */
public record Material(long id, String code, String name, MaterialUnit unit) {
    public Material {
        entityId(id);
        code = com.regulon.masterdata.domain.MasterDataValidation.code(code);
        name = required(name, "Name", 200);
        if (unit == null) invalid("Material unit is required");
    }
}

