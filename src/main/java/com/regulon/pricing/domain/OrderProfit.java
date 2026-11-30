package com.regulon.pricing.domain;

import java.util.List;

/**
 * Order profitability in the base currency. {@code locked} is true once the order is confirmed and rates and costs are
 * frozen; before that, today's rates and current costs are used. Totals include complete lines only.
 */
public record OrderProfit(long orderId, boolean locked, List<OrderProfitLine> lines, long revenueBaseMinor, long costBaseMinor,
                          Integer marginBp, boolean complete) {
    public OrderProfit { lines = List.copyOf(lines); }
}
