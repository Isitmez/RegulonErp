package com.regulon.activity.domain;

import java.time.LocalDate;
import java.util.List;

/**
 * Activity in a period: events per chart bucket, per module and per user (most active first), the number of users who
 * recorded something and the time of the latest event overall (UTC ISO text, null when there is none).
 */
public record ActivitySummary(LocalDate from, LocalDate to, long events, int users, List<Point> trend, List<Share> modules, List<Share> people,
                              String latest) {
    public ActivitySummary { trend = List.copyOf(trend); modules = List.copyOf(modules); people = List.copyOf(people); }

    public record Point(String label, LocalDate start, LocalDate end, long events) { }
    public record Share(String name, long events) { }
}
