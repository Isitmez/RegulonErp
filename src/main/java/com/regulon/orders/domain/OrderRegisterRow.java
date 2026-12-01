package com.regulon.orders.domain;

import java.time.LocalDate;

/**
 * An order for the order register: due date (null until scheduled), line and piece counts, quality-approved and shipped
 * pieces, and its value in the base currency (null when no line has a price yet).
 */
public record OrderRegisterRow(CustomerOrder order, String customer, LocalDate dueDate, int lines, int products, long pieces, long approved, long shipped,
                               Long valueBaseMinor) {
    public long remaining() { return Math.max(0, pieces - shipped); }

    public boolean open() { return order.status() != OrderStatus.FULFILLED && order.status() != OrderStatus.CANCELLED; }

    public boolean late(LocalDate today) { return open() && dueDate != null && dueDate.isBefore(today); }
}
