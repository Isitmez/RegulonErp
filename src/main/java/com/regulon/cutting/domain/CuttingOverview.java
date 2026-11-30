package com.regulon.cutting.domain;

import java.util.List;

/**
 * The cutting room: pieces of open work orders not cut yet, planned lays, pieces cut in the last 7 days, waste share of
 * metre/kilogram consumption in the last 30 days (basis points, null without data), what can be laid and recent lays.
 */
public record CuttingOverview(long piecesWaiting, long openLays, long cutLastWeek, Integer wasteBp, List<LayGroup> worklist, List<CuttingLay> lays) {
    public CuttingOverview { worklist = List.copyOf(worklist); lays = List.copyOf(lays); }
}
