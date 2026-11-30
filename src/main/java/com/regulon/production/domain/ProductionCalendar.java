package com.regulon.production.domain;

import java.math.BigInteger;
import java.time.DayOfWeek;
import java.time.LocalDate;

/** Working-day arithmetic and sewing durations for planning. */
public final class ProductionCalendar {
    /** Duration used when a product has no sewing operations to derive it from. */
    public static final int DEFAULT_DAYS = 5;

    private ProductionCalendar() { }

    public static boolean workday(LocalDate date, int workdaysPerWeek) {
        var day = date.getDayOfWeek();
        return switch (workdaysPerWeek) {
            case 7 -> true;
            case 6 -> day != DayOfWeek.SUNDAY;
            default -> day != DayOfWeek.SATURDAY && day != DayOfWeek.SUNDAY;
        };
    }

    /** The date itself when it is a working day, otherwise the next working day. */
    public static LocalDate firstWorkday(LocalDate date, int workdaysPerWeek) {
        var result = date;
        while (!workday(result, workdaysPerWeek)) result = result.plusDays(1);
        return result;
    }

    /** The working day after {@code date}. */
    public static LocalDate nextWorkday(LocalDate date, int workdaysPerWeek) { return firstWorkday(date.plusDays(1), workdaysPerWeek); }

    /** Last day of a job of {@code days} working days that starts on {@code start} (itself moved to a working day). */
    public static LocalDate end(LocalDate start, int days, int workdaysPerWeek) {
        var date = firstWorkday(start, workdaysPerWeek);
        for (int i = 1; i < days; i++) date = nextWorkday(date, workdaysPerWeek);
        return date;
    }

    /**
     * Working days to sew {@code quantity} pieces: quantity × SAM ÷ efficiency over the line's minutes per day, at least one.
     * {@code samMilli} null means the product has no operations and {@link #DEFAULT_DAYS} is used.
     */
    public static int days(long quantity, Long samMilli, int efficiencyBp, CapacitySettings line) {
        if (samMilli == null || samMilli <= 0) return DEFAULT_DAYS;
        // minutes = quantity × sam/1000 × 10000/efficiency; days = ceil(minutes / minutesPerDay)
        var numerator = BigInteger.valueOf(quantity).multiply(BigInteger.valueOf(samMilli)).multiply(BigInteger.TEN);
        var denominator = BigInteger.valueOf(efficiencyBp).multiply(BigInteger.valueOf(line.minutesPerDayForLine()));
        var parts = numerator.divideAndRemainder(denominator);
        long days = parts[0].longValueExact() + (parts[1].signum() > 0 ? 1 : 0);
        return (int) Math.max(1, Math.min(days, 3_650));
    }
}
