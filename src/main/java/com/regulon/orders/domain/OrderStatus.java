package com.regulon.orders.domain;

public enum OrderStatus {
    DRAFT, CONFIRMED, IN_PRODUCTION, PARTIALLY_FULFILLED, FULFILLED, CANCELLED;

    public boolean canManuallyTransitionTo(OrderStatus next) {
        return this == DRAFT && (next == CONFIRMED || next == CANCELLED)
                || this == CONFIRMED && next == CANCELLED;
    }
}
