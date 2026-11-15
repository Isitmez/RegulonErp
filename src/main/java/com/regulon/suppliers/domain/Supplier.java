package com.regulon.suppliers.domain;

import static com.regulon.masterdata.domain.MasterDataValidation.*;

/** Identifier zero represents a validated draft; persisted records have positive identifiers. */
public record Supplier(long id, String code, String name, String email, String phone) {
    public Supplier {
        entityId(id);
        code = com.regulon.masterdata.domain.MasterDataValidation.code(code);
        name = required(name, "Name", 200);
        email = com.regulon.masterdata.domain.MasterDataValidation.email(email);
        phone = optional(phone, "Phone", 40);
    }
}

