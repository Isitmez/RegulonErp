package com.regulon.cutting.domain;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import static com.regulon.masterdata.domain.MasterDataValidation.*;

/**
 * A lay to create: marker length and end allowance per ply in millimetres, plies, the extra allowance in basis points
 * for the other metre/kilogram materials, and the ratio (garments per ply) per production order. A null number is
 * generated (LAY-0001).
 */
public record LayInput(String layNumber, int markerLengthMm, int plies, int endAllowanceMm, int allowanceBp, Map<Long, Integer> ratios) {
    public LayInput {
        layNumber = layNumber == null || layNumber.isBlank() ? null : code(layNumber);
        if (markerLengthMm < 100 || markerLengthMm > 100_000) invalid("Marker length must be 0.1 to 100 m");
        if (plies < 1 || plies > 500) invalid("Plies must be 1 to 500");
        if (endAllowanceMm < 0 || endAllowanceMm > 2_000) invalid("End allowance must be 0 to 2 m per ply");
        if (allowanceBp < 0 || allowanceBp > 3_000) invalid("Allowance must be 0% to 30%");
        if (ratios == null || ratios.isEmpty() || ratios.size() > 30) invalid("A lay needs 1 to 30 sizes");
        var copy = new LinkedHashMap<Long, Integer>();
        int garments = 0;
        for (var entry : ratios.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) invalid("Size ratios are required");
            id(entry.getKey());
            if (entry.getValue() < 1 || entry.getValue() > 50) invalid("A size ratio must be 1 to 50");
            copy.put(entry.getKey(), entry.getValue());
            garments += entry.getValue();
        }
        if (garments > 50) invalid("A marker holds at most 50 garments");
        ratios = Collections.unmodifiableMap(copy);
    }

    public int garments() { return ratios.values().stream().mapToInt(Integer::intValue).sum(); }
}
