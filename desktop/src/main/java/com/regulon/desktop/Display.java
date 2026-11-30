package com.regulon.desktop;

import com.regulon.common.domain.RegulonException;
import java.math.BigDecimal;
import java.text.NumberFormat;
import java.util.Locale;

final class Display {
    private Display() { }
    static String number(long value) { return NumberFormat.getIntegerInstance(Locale.forLanguageTag("en-US")).format(value); }
    static String money(long minor) {
        return NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-US")).format(BigDecimal.valueOf(minor, 2));
    }
    static String quantity(long value) { return BigDecimal.valueOf(value, 3).stripTrailingZeros().toPlainString(); }
    static String status(Enum<?> status) {
        return switch (status.name()) {
            case "DRAFT" -> "Draft";
            case "CONFIRMED" -> "Confirmed";
            case "IN_PRODUCTION" -> "In production";
            case "PARTIALLY_FULFILLED" -> "Partially fulfilled";
            case "FULFILLED" -> "Fulfilled";
            case "CANCELLED" -> "Cancelled";
            case "PLANNED" -> "Planned";
            case "MATERIAL_PREPARATION" -> "Material preparation";
            case "CUTTING" -> "Cutting";
            case "SEWING" -> "Sewing";
            case "QUALITY_CONTROL" -> "Quality control";
            case "POSTED" -> "Posted";
            case "ORDERED" -> "Ordered";
            case "PARTIALLY_RECEIVED" -> "Partially received";
            case "RECEIVED" -> "Received";
            case "COMPLETED" -> "Completed";
            case "IN_PROGRESS" -> "In progress";
            case "PENDING" -> "Pending";
            case "DECIDED" -> "Decided";
            default -> status.name();
        };
    }
    static String unit(com.regulon.inventory.domain.MaterialUnit unit) {
        return switch (unit) { case METER -> "Meters"; case PIECE -> "Pieces"; case KILOGRAM -> "Kilograms"; };
    }
    static String role(com.regulon.security.domain.Role role) {
        return switch (role) { case ADMIN -> "Administrator"; case PRODUCTION_MANAGER -> "Production manager"; case INVENTORY_MANAGER -> "Inventory manager"; case PURCHASING_STAFF -> "Purchasing staff"; case QUALITY_INSPECTOR -> "Quality inspector"; case VIEWER -> "Viewer"; };
    }
    static String stockKind(String kind) {
        return switch (kind) { case "RECEIPT" -> "Receipt"; case "CONSUMPTION" -> "Consumption"; case "RESERVATION" -> "Reservation"; case "RELEASE" -> "Release"; case "RESERVED_CONSUMPTION" -> "Reserved consumption"; default -> kind; };
    }
    static String time(String utc) {
        try { return java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm").withZone(java.time.ZoneId.of("Europe/Istanbul")).format(java.time.Instant.parse(utc)); }
        catch (java.time.DateTimeException invalid) { return "—"; }
    }
    static String audit(String event) {
        return switch (event) {
            case "INITIAL_ADMIN_CREATED" -> "Initial administrator created"; case "LOGIN_SUCCEEDED" -> "Signed in";
            case "LOGIN_FAILED" -> "Sign-in failed"; case "LOGOUT" -> "Signed out"; case "USER_CREATED" -> "User created";
            case "ROLES_CHANGED" -> "Roles changed"; case "USER_ACTIVATED" -> "User activated";
            case "USER_DEACTIVATED" -> "User deactivated"; case "BACKUP_REQUESTED" -> "Backup requested";
            default -> "Security event";
        };
    }
    static String error(Throwable error) {
        if (error instanceof RegulonException known) return switch (known.code()) {
            case AUTHENTICATION -> "Invalid credentials or expired session. Sign in again.";
            case AUTHORIZATION -> "You do not have permission for this action.";
            case INVALID_INPUT -> "Check fields, quantities and selections. New passwords must contain 12-128 characters.";
            case BUSINESS_RULE -> "This record cannot be processed. Check its status, remaining quantity and prerequisites.";
            case NOT_FOUND -> "Record not found. Refresh the list.";
            case DUPLICATE_OPERATION -> "This record or operation already exists.";
            case DATABASE -> "Cannot access data. Wait for other operations to finish and retry.";
        };
        return "Operation could not be completed. Check the workspace and input fields, then retry.";
    }

    // ------------------------------------------------------------------ textile helpers

    private static final java.util.Map<String, String> LABELS = java.util.Map.of(
            "T_SHIRT", "T-shirt", "V_NECK", "V-neck", "NON_WOVEN", "Non-woven", "THREE_QUARTER", "Three-quarter",
            "MOCK_NECK", "Mock neck", "RECYCLED_POLYESTER", "Recycled polyester");

    /** Natural label for a textile enum constant (T_SHIRT -> T-shirt, POLO_COLLAR -> Polo collar). */
    static String label(Enum<?> value) {
        if (value == null) return "—";
        var special = LABELS.get(value.name());
        if (special != null) return special;
        String words = value.name().replace('_', ' ').toLowerCase(Locale.ROOT);
        return Character.toUpperCase(words.charAt(0)) + words.substring(1);
    }

    /** "95% Cotton · 5% Elastane", largest share first. */
    static String composition(java.util.Map<com.regulon.inventory.domain.Fiber, Integer> fibres) {
        if (fibres == null || fibres.isEmpty()) return "—";
        return fibres.entrySet().stream()
                .sorted(java.util.Map.Entry.<com.regulon.inventory.domain.Fiber, Integer>comparingByValue().reversed()
                        .thenComparing(java.util.Map.Entry.comparingByKey()))
                .map(e -> e.getValue() + "% " + label(e.getKey()))
                .collect(java.util.stream.Collectors.joining(" · "));
    }

    /** Millimetres as centimetres with at most one decimal. */
    static String cm(Integer mm) { return mm == null ? "—" : tenthsText(mm) + " cm"; }

    /** Per-mille as a percentage with at most one decimal. */
    static String percent(Integer perMille) { return perMille == null ? "—" : tenthsText(perMille) + "%"; }

    /** Tenths (mm or per-mille) as editable text: 185 -> "18.5", blank for null. */
    static String tenthsText(Integer tenths) { return tenths == null ? "" : BigDecimal.valueOf(tenths, 1).stripTrailingZeros().toPlainString(); }

    /** Parses "18,5" / "18.5" to 185 tenths; blank means not set. */
    static Integer tenths(String text) {
        String value = text == null ? "" : text.strip();
        if (value.isEmpty()) return null;
        if (!value.matches("[0-9]{1,6}([.,][0-9])?")) throw new IllegalArgumentException("Enter a number with at most one decimal.");
        return new BigDecimal(value.replace(',', '.')).movePointRight(1).intValueExact();
    }

    /** Parses an optional whole number; blank means not set. */
    static Integer whole(String text) {
        String value = text == null ? "" : text.strip();
        if (value.isEmpty()) return null;
        if (!value.matches("[0-9]{1,6}")) throw new IllegalArgumentException("Enter a whole number.");
        return Integer.parseInt(value);
    }

    /** Parses a positive quantity with up to three decimals ("1,25" m) into thousandths; blank means not set. */
    static Long thousandths(String text) {
        String value = text == null ? "" : text.strip();
        if (value.isEmpty()) return null;
        if (!value.matches("[0-9]{1,9}([.,][0-9]{1,3})?")) throw new IllegalArgumentException("Enter a quantity with at most three decimals.");
        long result = new BigDecimal(value.replace(',', '.')).movePointRight(3).longValueExact();
        if (result <= 0) throw new IllegalArgumentException("Quantities must be greater than zero.");
        return result;
    }
}
