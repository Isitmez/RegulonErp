package com.regulon.shipment.domain;

import static com.regulon.masterdata.domain.MasterDataValidation.*;

/** How a shipment is packed and carried. Weights are grams; cartons are counted per shipment line. */
public record Packing(int piecesPerCarton, Long grossWeightG, Long netWeightG, String carrier, String tracking) {
    public Packing {
        if (piecesPerCarton < 1 || piecesPerCarton > 10_000) invalid("Pieces per carton must be 1 to 10000");
        if (grossWeightG != null && (grossWeightG < 1 || grossWeightG > 1_000_000_000L)) invalid("Gross weight is out of range");
        if (netWeightG != null && (netWeightG < 1 || netWeightG > 1_000_000_000L)) invalid("Net weight is out of range");
        if (grossWeightG != null && netWeightG != null && netWeightG > grossWeightG) invalid("Net weight cannot exceed gross weight");
        carrier = optional(carrier, "Carrier", 120);
        tracking = optional(tracking, "Tracking number", 120);
    }

    /** Cartons for one line packed on its own: the last carton may be partly filled. */
    public long cartons(long pieces) { return pieces <= 0 ? 0 : (pieces + piecesPerCarton - 1) / piecesPerCarton; }
}
