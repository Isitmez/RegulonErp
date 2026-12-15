package com.regulon.purchasing.domain;

import static com.regulon.masterdata.domain.MasterDataValidation.*;

/** {@code shade} is optional (null when none); a new lot keeps it for good. */
public record ReceiptLineInput(long lineId, String lotCode, String rollCode, long quantity, String shade) {
    public ReceiptLineInput(long lineId, String lotCode, String rollCode, long quantity) { this(lineId, lotCode, rollCode, quantity, null); }

    public ReceiptLineInput {
        id(lineId);
        lotCode = required(lotCode, "Lot code", 128);
        rollCode = rollCode == null || rollCode.isBlank() ? "" : required(rollCode, "Roll code", 128);
        shade = shade == null || shade.isBlank() ? null : required(shade, "Shade", 40);
        PurchaseValidation.quantity(quantity);
    }
}
