package com.regulon.reporting.domain;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Splits a report period into chart buckets: days up to two weeks, weeks (from Monday) up to ~3 months, months beyond. */
public final class ReportPeriods {
    private ReportPeriods() { }

    /** One bucket: inclusive start and end, and a short label. */
    public record Bucket(String label, LocalDate start, LocalDate end) {
        public boolean contains(LocalDate date) { return date != null && !date.isBefore(start) && !date.isAfter(end); }
    }

    public static List<Bucket> buckets(LocalDate from, LocalDate to) {
        if (from == null || to == null || to.isBefore(from)) throw new IllegalArgumentException("Invalid period");
        long days = to.toEpochDay() - from.toEpochDay() + 1;
        var result = new ArrayList<Bucket>();
        if (days <= 14) {
            var format = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);
            for (var day = from; !day.isAfter(to); day = day.plusDays(1)) result.add(new Bucket(format.format(day), day, day));
        } else if (days <= 98) {
            var format = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);
            for (var start = from; !start.isAfter(to); ) {
                var end = start.with(DayOfWeek.SUNDAY); if (end.isAfter(to)) end = to;
                result.add(new Bucket(format.format(start), start, end));
                start = end.plusDays(1);
            }
        } else {
            var format = DateTimeFormatter.ofPattern("MMM yy", Locale.ENGLISH);
            for (var start = from; !start.isAfter(to); ) {
                var end = start.withDayOfMonth(start.lengthOfMonth()); if (end.isAfter(to)) end = to;
                result.add(new Bucket(format.format(start), start, end));
                start = end.plusDays(1);
            }
        }
        return List.copyOf(result);
    }

    /** Index of the bucket holding {@code date}, or -1. */
    public static int index(List<Bucket> buckets, LocalDate date) {
        for (int i = 0; i < buckets.size(); i++) if (buckets.get(i).contains(date)) return i;
        return -1;
    }
}
