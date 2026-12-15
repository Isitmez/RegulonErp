package com.regulon.production.domain;

import java.time.LocalDate;

/** A production order with what the planning board shows next to it. {@code dueDate} is the order's due date, if set. */
public record BoardItem(ProductionOrder production, long orderId, String orderNumber, long customerId, String customer, long productId,
                        String productCode, String productName, String sku, String size, String colour, LocalDate dueDate) { }
