package com.regulon.purchasing.domain;

import com.regulon.pricing.domain.PurchaseValuation;
import java.time.LocalDate;
import java.util.List;

/** Purchase orders with supplier, value, expected date and receipt progress, plus purchase suggestions. */
public record PurchasingOverview(List<PurchaseRow> orders, List<PurchaseSuggestion> suggestions) {
    public PurchasingOverview { orders = List.copyOf(orders); suggestions = List.copyOf(suggestions); }

    /** {@code ordered} and {@code received} are thousandths summed over all lines. */
    public record PurchaseRow(PurchaseOrder order, String supplier, PurchaseValuation value, LocalDate expected, long ordered, long received) {
        public boolean open() { return order.status() == PurchaseStatus.ORDERED || order.status() == PurchaseStatus.PARTIALLY_RECEIVED; }
        public boolean late(LocalDate today) { return open() && expected != null && expected.isBefore(today); }
    }
}
