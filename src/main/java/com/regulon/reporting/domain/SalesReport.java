package com.regulon.reporting.domain;

import java.time.LocalDate;
import java.util.List;

/**
 * Orders created in a period (not cancelled), in TRY: revenue at the order line prices and rates, cost of the lines that
 * have one, margin on the costed revenue, per chart bucket, per customer and per product. Drafts are the pipeline.
 */
public record SalesReport(LocalDate from, LocalDate to, int orders, long pieces, long revenueMinor, long costedRevenueMinor, long costMinor,
                          Integer marginBp, int drafts, long pipelineMinor, List<Point> trend, List<Customer> customers, List<Product> products) {
    public SalesReport { trend = List.copyOf(trend); customers = List.copyOf(customers); products = List.copyOf(products); }

    public record Point(String label, LocalDate start, LocalDate end, long revenueMinor, int orders, long pieces) { }
    public record Customer(long customerId, String name, int orders, long pieces, long revenueMinor, Integer marginBp) { }
    public record Product(long productId, String code, String name, long pieces, long revenueMinor, Integer marginBp) { }

    /** Average revenue per confirmed order, or 0. */
    public long averageOrderMinor() { return orders == 0 ? 0 : revenueMinor / orders; }
}
