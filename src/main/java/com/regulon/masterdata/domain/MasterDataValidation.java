package com.regulon.masterdata.domain;

import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import java.util.Locale;

public final class MasterDataValidation {
    private MasterDataValidation() {}

    public static String code(String value) {
        String normalized = required(value, "Code", 64).toUpperCase(Locale.ROOT);
        if (!normalized.matches("[A-Z0-9][A-Z0-9._-]{0,63}")) invalid("Code must use ASCII letters, digits, dot, underscore or hyphen");
        return normalized;
    }

    public static String required(String value, String field, int maximum) {
        if (value == null) invalid(field + " is required");
        String normalized = value.strip();
        if (normalized.isBlank() || normalized.length() > maximum || normalized.codePoints().anyMatch(Character::isISOControl)) {
            invalid(field + " must contain 1 to " + maximum + " printable characters");
        }
        return normalized;
    }

    public static String optional(String value, String field, int maximum) {
        return value == null || value.isBlank() ? null : required(value, field, maximum);
    }

    public static String email(String value) {
        String email = optional(value, "Email", 254);
        if (email != null && !email.matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")) invalid("Email is invalid");
        return email;
    }

    public static long id(long id) {
        if (id <= 0) invalid("Identifier must be positive");
        return id;
    }

    public static void entityId(long id) {
        if (id < 0) invalid("Identifier cannot be negative");
    }

    public static void page(int limit, int offset) {
        if (limit < 1 || limit > 500 || offset < 0) invalid("Page limit must be 1 to 500 and offset cannot be negative");
    }

    public static void invalid(String message) {
        throw new RegulonException(ErrorCode.INVALID_INPUT, message);
    }
}
