package com.regulon.inventory.domain;

import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.masterdata.domain.MasterDataValidation;

/** Material quantities are thousandths of the material's base unit. */
public final class StockQuantities {
    public static final long SCALE = 1_000;
    public static final long MAXIMUM = 1_000_000_000_000L;
    private StockQuantities() { }

    public static long positive(long quantity) {
        if (quantity <= 0 || quantity > MAXIMUM) throw new RegulonException(ErrorCode.INVALID_INPUT,
                "Quantity must be positive and at most " + MAXIMUM + " fixed-point units");
        return quantity;
    }

    public static void forUnit(long quantity, MaterialUnit unit) {
        positive(quantity);
        if (unit == MaterialUnit.PIECE && quantity % SCALE != 0) {
            throw new RegulonException(ErrorCode.INVALID_INPUT, "Piece quantities must be whole units");
        }
    }

    /** A quantity in thousandths as people read it: "12.5 m", "40 pcs". */
    public static String describe(long quantity, MaterialUnit unit) {
        String number = java.math.BigDecimal.valueOf(quantity, 3).stripTrailingZeros().toPlainString();
        return number + switch (unit) { case METER -> " m"; case KILOGRAM -> " kg"; case PIECE -> " pcs"; };
    }

    public static String text(String text, String field) {
        return MasterDataValidation.required(text, field, 128);
    }
}
