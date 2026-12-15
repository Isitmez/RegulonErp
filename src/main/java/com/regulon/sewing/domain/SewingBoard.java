package com.regulon.sewing.domain;

import java.time.LocalDate;
import java.util.List;

/**
 * The sewing floor on {@code day}: pieces in sewing, pieces cut but not received, the day's output and efficiency over
 * all active lines (basis points, null without standard minutes), open work, waiting cut batches, line results and the
 * output of the last seven days.
 */
public record SewingBoard(LocalDate day, long inSewing, long waitingFromCutting, long outputToday, Integer efficiencyBp,
                          List<Work> work, List<Waiting> waiting, List<LineDay> lines, List<DayOutput> week) {
    public SewingBoard { work = List.copyOf(work); waiting = List.copyOf(waiting); lines = List.copyOf(lines); week = List.copyOf(week); }

    /** An open sewing record. {@code reserved} pieces are sent to a subcontractor; {@code samMilli} null = no operations. */
    public record Work(long recordId, String sewingNumber, long productionId, String productionNumber, String orderNumber, String customer,
                       String productCode, String productName, String size, String colour, Long lineId, String lineCode,
                       long received, long completed, long rejected, long reserved, Long samMilli, LocalDate due) {
        public long pending() { return received - completed - rejected; }
        /** Pieces the floor can still finish (pending minus subcontracted). */
        public long available() { return Math.max(0, pending() - reserved); }
    }

    /** A completed cutting batch with pieces not received into sewing yet. */
    public record Waiting(long cuttingId, String cuttingNumber, long productionId, String productionNumber, String productCode, String size,
                          String colour, long quantity) { }

    /**
     * A line's day: output, rejects, earned standard minutes (thousandths), available operator minutes, efficiency
     * (earned ÷ available, basis points), target pieces at the costing efficiency for its current work, and its WIP.
     */
    public record LineDay(SewingLine line, long output, long rejected, long earnedMilli, long availableMinutes, Integer efficiencyBp,
                          Long targetPieces, long wip) { }

    public record DayOutput(LocalDate day, long completed, long rejected) { }
}
