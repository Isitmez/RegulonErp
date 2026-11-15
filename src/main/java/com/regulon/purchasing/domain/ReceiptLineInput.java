package com.regulon.purchasing.domain;

import static com.regulon.masterdata.domain.MasterDataValidation.*;

public record ReceiptLineInput(long lineId, String lotCode, String rollCode, long quantity) {
    public ReceiptLineInput {
        id(lineId);
        lotCode = required(lotCode, "Lot code", 128);
        rollCode = rollCode == null || rollCode.isBlank() ? "" : required(rollCode, "Roll code", 128);
        PurchaseValidation.quantity(quantity);
    }
}
