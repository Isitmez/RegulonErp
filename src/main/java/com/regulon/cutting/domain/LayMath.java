package com.regulon.cutting.domain;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Arithmetic of a cutting lay (pastal): pieces per size = ratio × plies, fabric = (marker + end allowance) × plies.
 * Lengths are millimetres, which are also thousandths of a metre, so a length is directly a metre quantity.
 */
public final class LayMath {
    /** Garments in one marker that {@link #suggest} will not exceed by default. */
    public static final int DEFAULT_MAX_GARMENTS = 8;

    private LayMath() { }

    /** Ratio per key and plies of a suggested lay, with the pieces it cuts. Empty ratios when nothing is open. */
    public record Suggestion(Map<Long, Integer> ratios, int plies, long pieces) {
        public Suggestion { ratios = Map.copyOf(ratios); }
    }

    /**
     * The lay that cuts the most open pieces without exceeding any size's open quantity: tries every ply count up to
     * {@code maxPlies}, ratio = open ÷ plies (rounded down), at most {@code maxGarments} garments per marker. Ties go to
     * fewer garments in the marker (a shorter marker), then more plies.
     */
    public static Suggestion suggest(Map<Long, Long> open, int maxPlies, int maxGarments) {
        if (maxPlies < 1 || maxGarments < 1) throw new IllegalArgumentException("Plies and garments must be positive");
        Suggestion best = new Suggestion(Map.of(), 0, 0);
        int bestGarments = Integer.MAX_VALUE;
        for (int plies = 1; plies <= maxPlies; plies++) {
            var ratios = new LinkedHashMap<Long, Integer>();
            int garments = 0;
            for (var entry : open.entrySet()) {
                long ratio = Math.min(entry.getValue() / plies, 50);
                if (ratio > 0) { ratios.put(entry.getKey(), (int) ratio); garments += (int) ratio; }
            }
            if (garments == 0 || garments > maxGarments) continue;
            long pieces = (long) garments * plies;
            if (pieces > best.pieces() || (pieces == best.pieces() && garments < bestGarments)
                    || (pieces == best.pieces() && garments == bestGarments && plies > best.plies())) {
                best = new Suggestion(ratios, plies, pieces);
                bestGarments = garments;
            }
        }
        return best;
    }

    /** Fabric of a lay in thousandths of a metre (= millimetres). */
    public static long fabricMetres(int markerLengthMm, int endAllowanceMm, int plies) {
        return Math.multiplyExact((long) markerLengthMm + endAllowanceMm, plies);
    }

    /** Thousandths of a kilogram (grams) of a length of fabric: metres × width × g/m², rounded up. */
    public static long kilograms(long metreMilli, int widthMm, int gsm) {
        long grams = Math.multiplyExact(Math.multiplyExact(metreMilli, widthMm), gsm);
        return Math.ceilDiv(grams, 1_000_000L);
    }

    /** Length in millimetres of fabric that weighs {@code kilogramMilli} thousandths of a kilogram; inverse of {@link #kilograms}. */
    public static long metresOfWeight(long kilogramMilli, int widthMm, int gsm) {
        return Math.ceilDiv(Math.multiplyExact(kilogramMilli, 1_000_000L), (long) widthMm * gsm);
    }

    /**
     * Marker length estimated from the recipe: garments per marker × fabric per garment. {@code perPiece} is the main
     * fabric per garment in thousandths of a metre.
     */
    public static long estimateMarkerMm(Map<Long, Integer> ratios, Map<Long, Long> perPiece) {
        long total = 0;
        for (var entry : ratios.entrySet()) total = Math.addExact(total, Math.multiplyExact((long) entry.getValue(), perPiece.getOrDefault(entry.getKey(), 0L)));
        return total;
    }
}
