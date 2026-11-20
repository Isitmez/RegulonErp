package com.regulon.desktop;

import com.regulon.common.domain.RegulonException;
import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.NumberFormat;
import java.util.Currency;
import java.util.Locale;

final class Display {
    private Display() { }
    static String number(long value) { return NumberFormat.getIntegerInstance(Locale.forLanguageTag("en-US")).format(value); }
    static String money(long minor) {
        var format = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-US"));
        format.setCurrency(Currency.getInstance("TRY"));
        if (format instanceof DecimalFormat decimal) {
            var symbols = decimal.getDecimalFormatSymbols();
            symbols.setCurrencySymbol("₺");
            decimal.setDecimalFormatSymbols(symbols);
        }
        return format.format(BigDecimal.valueOf(minor, 2));
    }
    static String quantity(long value) { return BigDecimal.valueOf(value, 3).stripTrailingZeros().toPlainString(); }
    static String percentBp(int basisPoints) { return BigDecimal.valueOf(basisPoints, 2).stripTrailingZeros().toPlainString() + "%"; }
    static String decimalMinor(long minor) { return BigDecimal.valueOf(minor, 2).stripTrailingZeros().toPlainString(); }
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
        return switch (kind) { case "RECEIPT" -> "Receipt"; case "CONSUMPTION" -> "Consumption"; case "RESERVE", "RESERVATION" -> "Reservation"; case "RELEASE" -> "Release"; case "RESERVATION_CONSUMPTION", "RESERVED_CONSUMPTION" -> "Reserved consumption"; default -> kind; };
    }
    static String time(String utc) {
        try { return java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm").withZone(java.time.ZoneId.of("Europe/Istanbul")).format(java.time.Instant.parse(utc)); }
        catch (java.time.DateTimeException invalid) { return "—"; }
    }
    static String audit(String event) {
        return switch (event) {
            case "INITIAL_ADMIN_CREATED" -> "Initial administrator created"; case "LOGIN_SUCCEEDED" -> "Signed in";
            case "LOGIN_FAILED" -> "Sign-in failed"; case "ACCOUNT_LOCKED" -> "Account locked";
            case "LOGOUT" -> "Signed out"; case "USER_CREATED" -> "User created";
            case "ROLES_CHANGED" -> "Roles changed"; case "USER_ACTIVATED" -> "User activated";
            case "USER_DEACTIVATED" -> "User deactivated"; case "PASSWORD_RESET" -> "Password reset / unlocked";
            case "PASSWORD_CHANGED" -> "Password changed"; case "BACKUP_REQUESTED" -> "Backup requested";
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
}
