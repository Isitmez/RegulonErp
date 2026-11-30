package com.regulon.pricing.domain;

import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Integer money arithmetic. Amounts are minor units (two decimals), exchange rates are micros
 * (base-currency units per one foreign unit × 1 000 000) and margins are basis points (1/100 %).
 */
public final class Money {
    public static final String BASE = "TRY";
    public static final long RATE_SCALE = 1_000_000L;
    public static final long MAXIMUM = 1_000_000_000_000_000L;
    public static final long MAX_RATE = 1_000_000_000_000L;
    private Money() { }

    /** Converts an amount in a foreign currency to the base currency. */
    public static long toBase(long amountMinor, long rateMicros) {
        return scale(amountMinor, rateMicros, RATE_SCALE, RoundingMode.HALF_UP);
    }

    /** Converts a base-currency amount to a foreign currency. */
    public static long fromBase(long baseMinor, long rateMicros, RoundingMode rounding) {
        return scale(baseMinor, RATE_SCALE, rateMicros, rounding);
    }

    /** Total of {@code quantity} thousandths of a base unit at a unit price. */
    public static long lineTotal(long quantityThousandths, long unitPriceMinor) {
        return scale(quantityThousandths, unitPriceMinor, 1_000, RoundingMode.HALF_UP);
    }

    /** {@code amount × bp / 10000}. */
    public static long share(long amountMinor, long bp, RoundingMode rounding) {
        return scale(amountMinor, bp, 10_000, rounding);
    }

    public static long times(long unitMinor, long count) {
        return scale(unitMinor, count, 1, RoundingMode.UNNECESSARY);
    }

    public static long add(long first, long second) {
        try {
            long total = Math.addExact(first, second);
            if (total > MAXIMUM) throw overflow(null);
            return total;
        } catch (ArithmeticException failure) { throw overflow(failure); }
    }

    /** Margin on price in basis points, or null when the price is zero. May be negative. */
    public static Integer marginBp(long priceMinor, long costMinor) {
        if (priceMinor <= 0) return null;
        return BigDecimal.valueOf(priceMinor - costMinor).multiply(BigDecimal.valueOf(10_000))
                .divide(BigDecimal.valueOf(priceMinor), 0, RoundingMode.HALF_UP).intValue();
    }

    /** Smallest price whose margin over {@code cost} is at least {@code marginBp}. */
    public static long priceForMargin(long costMinor, int marginBp) {
        if (marginBp < 0 || marginBp > 9_500) throw new RegulonException(ErrorCode.INVALID_INPUT, "Target margin must be 0% to 95%");
        return scale(costMinor, 10_000, 10_000 - marginBp, RoundingMode.CEILING);
    }

    public static long amount(long value, String field) {
        if (value < 0 || value > MAXIMUM) throw new RegulonException(ErrorCode.INVALID_INPUT, field + " must be between 0 and " + MAXIMUM + " minor units");
        return value;
    }

    public static long rate(long micros) {
        if (micros < 1 || micros > MAX_RATE) throw new RegulonException(ErrorCode.INVALID_INPUT, "Exchange rate must be positive");
        return micros;
    }

    private static long scale(long value, long multiplier, long divisor, RoundingMode rounding) {
        try {
            long result = BigDecimal.valueOf(value).multiply(BigDecimal.valueOf(multiplier))
                    .divide(BigDecimal.valueOf(divisor), 0, rounding).longValueExact();
            if (Math.abs(result) > MAXIMUM) throw overflow(null);
            return result;
        } catch (ArithmeticException failure) { throw overflow(failure); }
    }

    private static RegulonException overflow(Throwable cause) {
        return new RegulonException(ErrorCode.BUSINESS_RULE, "Amount exceeds the supported monetary range", cause);
    }
}
