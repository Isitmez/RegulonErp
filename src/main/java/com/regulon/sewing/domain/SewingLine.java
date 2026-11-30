package com.regulon.sewing.domain;

import static com.regulon.masterdata.domain.MasterDataValidation.*;

/** A sewing line (bant): operators and working minutes per day. {@code id} 0 = a new line. */
public record SewingLine(long id, String code, String name, int operators, int minutesPerDay, boolean active) {
    public SewingLine {
        entityId(id);
        code = com.regulon.masterdata.domain.MasterDataValidation.code(code);
        name = required(name, "Line name", 200);
        if (operators < 1 || operators > 1_000) invalid("Operators must be 1 to 1000");
        if (minutesPerDay < 60 || minutesPerDay > 1_440) invalid("Working minutes per day must be 60 to 1440");
    }

    /** Operator minutes the line can work in a day. */
    public long availableMinutes() { return (long) operators * minutesPerDay; }
}
