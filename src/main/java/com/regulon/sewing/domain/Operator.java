package com.regulon.sewing.domain;

import java.util.Locale;
import static com.regulon.masterdata.domain.MasterDataValidation.*;

/**
 * A sewing operator. {@code code} is the badge scanned at the station (case-insensitive, stored upper case);
 * {@code lineId} null = not assigned to a line. {@code id} 0 = a new operator.
 */
public record Operator(long id, String code, String name, Long lineId, boolean active) {
    public Operator {
        entityId(id);
        code = required(code, "Badge code", 32).toUpperCase(Locale.ROOT);
        if (!code.matches("[A-Z0-9][A-Z0-9._-]{0,31}")) invalid("Badge code must use ASCII letters, digits, dot, underscore or hyphen");
        name = required(name, "Operator name", 80);
        if (lineId != null && lineId <= 0) invalid("Line identifier must be positive");
    }
}
