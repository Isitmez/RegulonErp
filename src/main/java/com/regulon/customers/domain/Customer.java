package com.regulon.customers.domain;

import static com.regulon.masterdata.domain.MasterDataValidation.*;

/** Identifier zero represents a validated draft; persisted records have positive identifiers. */
public record Customer(long id, String code, String name, String email, String phone) {
    public Customer {
        entityId(id);
        code = com.regulon.masterdata.domain.MasterDataValidation.code(code);
        name = required(name, "Name", 200);
        email = com.regulon.masterdata.domain.MasterDataValidation.email(email);
        phone = optional(phone, "Phone", 40);
    }
}

