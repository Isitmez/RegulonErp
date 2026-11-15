package com.regulon.inventory.domain;

import static com.regulon.masterdata.domain.MasterDataValidation.*;

/** Identifier zero represents a validated draft; persisted records have positive identifiers. */
public record Warehouse(long id, String code, String name) {
    public Warehouse {
        entityId(id);
        code = com.regulon.masterdata.domain.MasterDataValidation.code(code);
        name = required(name, "Name", 200);
    }
}

