package com.regulon.routing.domain;

import static com.regulon.masterdata.domain.MasterDataValidation.*;

/** Library operation with its standard allowed minutes (SAM) in thousandths of a minute. */
public record SewingOperation(long id, String code, String name, Machine machine, long samMilli) {
    public SewingOperation {
        entityId(id);
        code = com.regulon.masterdata.domain.MasterDataValidation.code(code);
        name = required(name, "Operation name", 120);
        if (machine == null) invalid("Machine is required");
        RoutingStep.sam(samMilli);
    }
}
