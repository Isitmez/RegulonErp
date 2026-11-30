package com.regulon.pricing.domain;

import java.util.Locale;
import static com.regulon.masterdata.domain.MasterDataValidation.*;

public record Currency(String code, String name, String symbol) {
    public Currency {
        code = code(code);
        name = required(name, "Currency name", 80);
        symbol = required(symbol, "Currency symbol", 8);
    }

    /** Normalises and validates a three-letter currency code. */
    public static String code(String value) {
        String code = required(value, "Currency", 3).toUpperCase(Locale.ROOT);
        if (!code.matches("[A-Z]{3}")) invalid("Currency must be a three-letter code such as USD");
        return code;
    }
}
