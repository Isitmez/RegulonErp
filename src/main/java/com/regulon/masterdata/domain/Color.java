package com.regulon.masterdata.domain;

import java.util.Locale;
import static com.regulon.masterdata.domain.MasterDataValidation.*;

/** Palette colour used for product variants. Identifier zero represents a validated draft. */
public record Color(long id, String code, String name, String pantone, String hex) {
    public Color {
        entityId(id);
        code = MasterDataValidation.code(code);
        name = required(name, "Colour name", 80);
        pantone = optional(pantone, "Pantone reference", 40);
        hex = optional(hex, "Hex colour", 7);
        if (hex != null) {
            hex = hex.toUpperCase(Locale.ROOT);
            if (!hex.matches("#[0-9A-F]{6}")) invalid("Hex colour must look like #1F2A44");
        }
    }
}
