package com.regulon.sewing.domain;

import java.time.LocalDate;
import java.util.List;

/**
 * What the line TV screen (andon) shows for one line on {@code day}: the line's results from the sewing board
 * ({@code today}: output, rejects, efficiency, target, WIP), the work currently on the line (the open work with the
 * most pieces still to sew, null when the line is empty), the output per local hour and the pace against the target.
 */
public record LineAndon(LocalDate day, SewingBoard.LineDay today, SewingBoard.Work current, List<Hour> hours, Integer paceBp) {
    public LineAndon { hours = List.copyOf(hours); }

    /** Completed and rejected pieces in one local hour (0–23) of the day. */
    public record Hour(int hour, long completed, long rejected) { }

    public SewingLine line() { return today.line(); }

    /** Working hours of the line in a day. */
    public double workingHours() { return line().minutesPerDay() / 60.0; }

    /** Pieces per working hour at the target pace (target ÷ working hours); null without a target. */
    public Double hourlyTarget() { return today.targetPieces() == null ? null : today.targetPieces() / workingHours(); }

    /** Colour band of the pace: GREEN at 85 % of the target pace or more, AMBER from 60 %, RED below, NONE without a target. */
    public Pace pace() { return Pace.of(paceBp); }

    public enum Pace {
        GREEN, AMBER, RED, NONE;

        /** The band of a share of the target pace in basis points (null = NONE). */
        public static Pace of(Integer bp) {
            if (bp == null) return NONE;
            return bp >= 8_500 ? GREEN : bp >= 6_000 ? AMBER : RED;
        }
    }
}
