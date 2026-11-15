package com.regulon.orders.domain;

public record CustomerOrder(long id, String orderNumber, long customerId, OrderStatus status,
                            long createdBy, String createdAt) { }
