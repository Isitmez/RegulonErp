package com.regulon.reporting.domain;

import java.time.LocalDate;
import java.util.List;

/**
 * Shop floor and delivery in a period: pieces cut, sewn (finished), approved and rejected by quality, sewing rejects,
 * cutting waste of metre/kilogram consumption, pieces shipped and on-time dispatch against order due dates.
 */
public record OperationsReport(LocalDate from, LocalDate to, long cut, long sewn, long approved, long qualityRejected, long sewingRejected,
                               Integer firstPassYieldBp, Integer wasteBp, long shipped, int shipmentsOnTime, int shipmentsLate,
                               List<Point> trend, List<Product> products, List<LateShipment> late) {
    public OperationsReport { trend = List.copyOf(trend); products = List.copyOf(products); late = List.copyOf(late); }

    public record Point(String label, LocalDate start, LocalDate end, long cut, long sewn, long approved, long rejected, long shipped) { }
    public record Product(long productId, String code, String name, long cut, long sewn, long approved, long rejected, long shipped) { }
    /** A dispatched shipment that left after its order's due date. */
    public record LateShipment(String shipmentNumber, String orderNumber, String customer, LocalDate due, LocalDate dispatched, long pieces) {
        public long daysLate() { return dispatched.toEpochDay() - due.toEpochDay(); }
    }

    /** On-time dispatch share in basis points, or null without dispatches that have a due date. */
    public Integer onTimeBp() { int all = shipmentsOnTime + shipmentsLate; return all == 0 ? null : (int) Math.round(shipmentsOnTime * 10_000.0 / all); }
}
