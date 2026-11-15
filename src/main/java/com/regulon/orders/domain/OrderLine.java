package com.regulon.orders.domain;

import static com.regulon.masterdata.domain.MasterDataValidation.invalid;

public record OrderLine(long id, long orderId, long variantId, long quantity) {
    public OrderLine {
        if (quantity <= 0 || quantity > 1_000_000_000L) invalid("Order quantity must be 1 to 1000000000 whole units");
    }
}
