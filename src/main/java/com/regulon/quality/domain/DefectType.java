package com.regulon.quality.domain;

import static com.regulon.masterdata.domain.MasterDataValidation.*;

/** One entry of the defect catalogue. Inactive defects stay on old inspections but are not offered for new ones. */
public record DefectType(long id, String code, String name, DefectCategory category, Severity severity, boolean active) {
    public DefectType {
        entityId(id);
        code = com.regulon.masterdata.domain.MasterDataValidation.code(code);
        name = required(name, "Defect name", 120);
        if (category == null) invalid("Defect category is required");
        if (severity == null) invalid("Defect severity is required");
    }
}
