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
        return switch (role) { case ADMIN -> "Administrator"; case PRODUCTION_MANAGER -> "Production manager"; case INVENTORY_MANAGER -> "Inventory manager"; case PURCHASING_STAFF -> "Purchasing staff"; case QUALITY_INSPECTOR -> "Quality inspector"; case ACCOUNTING_STAFF -> "Accounting staff"; case VIEWER -> "Viewer"; };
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
            case "USER_DEACTIVATED" -> "User deactivated"; case "BACKUP_REQUESTED" -> "Backup created";
            case "ACCOUNT_LOCKED" -> "Account locked"; case "ACCOUNT_UNLOCKED" -> "Account unlocked"; case "PASSWORD_RESET" -> "Password reset";
            default -> "Security event";
        };
    }
    static String error(Throwable error) {
        if (error instanceof RegulonException known) return switch (known.code()) {
            case AUTHENTICATION -> "Invalid credentials or expired session. Sign in again.";
            case AUTHORIZATION -> "You do not have permission for this action.";
            case INVALID_INPUT -> known.getMessage() == null || known.getMessage().isBlank()
                    ? "Check fields, quantities and selections. New passwords must contain 12-128 characters." : known.getMessage();
            case BUSINESS_RULE -> known.getMessage() == null || known.getMessage().isBlank()
                    ? "This record cannot be processed. Check its status, remaining quantity and prerequisites." : known.getMessage();
            case NOT_FOUND -> "Record not found. Refresh the list.";
            case DUPLICATE_OPERATION -> "This record or operation already exists.";
            case DATABASE -> databaseError(known);
        };
        return "Operation could not be completed. Check the workspace and input fields, then retry.";
    }

    private static String databaseError(Throwable error) {
        String state = "";
        for (var cause = error; cause != null; cause = cause.getCause())
            if (cause instanceof java.sql.SQLException sql && sql.getSQLState() != null) { state = sql.getSQLState(); break; }
        if (state.startsWith("08")) return "Cannot reach the database server. Check that it is running and on the same network, and the address and port under \"Server…\" on the sign-in screen.";
        return switch (state) {
            case "28P01" -> "The database server refused the user name or password. Check \"Server…\" on the sign-in screen.";
            case "28000" -> "The database server does not accept this user from this computer. Its network access (pg_hba.conf) must allow it.";
            case "3D000" -> "The database server has no database with this name. Check \"Server…\" on the sign-in screen.";
            default -> "Cannot access data. Wait for other operations to finish and retry.";
        };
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

    /** Upper-case stored names as sentence case: "HEATHER GREY" -> "Heather grey". */
    static String title(String value) {
        if (value == null || value.isBlank()) return "—";
        String words = value.strip().toLowerCase(Locale.ROOT);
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

    // ------------------------------------------------------------------ commercial helpers

    /** "$5.90", "€6.90", "₺549.90"; other currencies as "12.50 CHF". */
    static String money(long minor, String currency) {
        var format = NumberFormat.getNumberInstance(Locale.forLanguageTag("en-US"));
        format.setMinimumFractionDigits(2); format.setMaximumFractionDigits(2);
        String amount = format.format(BigDecimal.valueOf(minor, 2));
        String symbol = currency == null ? null : switch (currency) { case "TRY" -> "₺"; case "USD" -> "$"; case "EUR" -> "€"; case "GBP" -> "£"; default -> null; };
        return symbol == null ? amount + (currency == null ? "" : " " + currency) : (minor < 0 ? "-" + symbol + amount.substring(1) : symbol + amount);
    }

    static String lira(Long minor) { return minor == null ? "—" : money(minor, "TRY"); }

    /** Exchange rate micros with four decimals: 42475000 -> "42.4750". */
    static String rate(Long micros) { return micros == null ? "—" : BigDecimal.valueOf(micros, 6).setScale(4, java.math.RoundingMode.HALF_UP).toPlainString(); }

    /** Basis points as a percentage with one decimal: 3620 -> "36.2%". */
    static String margin(Integer bp) { return bp == null ? "—" : BigDecimal.valueOf(bp, 2).setScale(1, java.math.RoundingMode.HALF_UP).toPlainString() + "%"; }

    /** Basis points as editable percentage text: 1250 -> "12.5", blank for null. */
    static String percentText(Integer bp) { return bp == null ? "" : BigDecimal.valueOf(bp, 2).stripTrailingZeros().toPlainString(); }

    /** Minor units as editable text: 590 -> "5.90". */
    static String amountText(Long minor) { return minor == null ? "" : BigDecimal.valueOf(minor, 2).toPlainString(); }

    /** Parses an amount with up to two decimals ("5,90") into minor units; blank means not set. */
    static Long minor(String text) {
        String value = text == null ? "" : text.strip();
        if (value.isEmpty()) return null;
        if (!value.matches("[0-9]{1,13}([.,][0-9]{1,2})?")) throw new IllegalArgumentException("Enter an amount with at most two decimals and no thousands separators.");
        return new BigDecimal(value.replace(',', '.')).movePointRight(2).longValueExact();
    }

    /** Parses an exchange rate with up to six decimals into micros. */
    static long micros(String text) {
        String value = text == null ? "" : text.strip();
        if (!value.matches("[0-9]{1,6}([.,][0-9]{1,6})?")) throw new IllegalArgumentException("Enter the rate as TRY per unit, e.g. 42.4750.");
        long result = new BigDecimal(value.replace(',', '.')).movePointRight(6).longValueExact();
        if (result <= 0) throw new IllegalArgumentException("The rate must be greater than zero.");
        return result;
    }

    /** Parses a percentage with up to two decimals into basis points; blank means not set. */
    static Integer basisPoints(String text, boolean allowNegative) {
        String value = text == null ? "" : text.strip().replace("%", "");
        if (value.isEmpty()) return null;
        if (!value.matches((allowNegative ? "-?" : "") + "[0-9]{1,4}([.,][0-9]{1,2})?")) throw new IllegalArgumentException("Enter a percentage such as 12.5.");
        return new BigDecimal(value.replace(',', '.')).movePointRight(2).intValueExact();
    }
}
