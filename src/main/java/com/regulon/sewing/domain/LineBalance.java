package com.regulon.sewing.domain;

import java.util.List;

/**
 * A balancing plan for one style on one line: the stations from {@link LineBalancer}, the line's available minutes and
 * planning efficiency, and the styles that can be balanced on it (with routing; most work on the line first).
 */
public record LineBalance(SewingLine line, Style style, int efficiencyBp, LineBalancer.Result result, List<Style> styles) {
    public LineBalance { styles = List.copyOf(styles); }

    /** A style with a routing; {@code wipPieces} is its open sewing work on the line. */
    public record Style(long productId, String code, String name, long samMilli, long wipPieces) { }

    /** Expected pieces in one working day of the line at the plan's bottleneck. */
    public long piecesPerDay() { return result.piecesPerHour() * line.minutesPerDay() / 60; }
}
