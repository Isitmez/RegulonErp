package com.regulon.orders.domain;

public record OrderHistory(long id, long orderId, OrderStatus fromStatus, OrderStatus toStatus,
                           long actorUserId, String occurredAt) { }
