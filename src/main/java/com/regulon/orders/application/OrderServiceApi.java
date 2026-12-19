package com.regulon.orders.application;

import com.regulon.orders.domain.*;
import com.regulon.security.domain.Session;
import java.util.List;

public interface OrderServiceApi {
    CustomerOrder create(Session session, String orderNumber, long customerId);
    OrderLine addLine(Session session, long orderId, long variantId, long quantity);
    OrderLine updateLine(Session session, long lineId, long quantity);
    void removeLine(Session session, long lineId);
    List<OrderLine> setProductQuantities(Session session, long orderId, long productId, java.util.Map<Long, Long> quantities);
    CustomerOrder confirm(Session session,long orderId);
    CustomerOrder cancel(Session session,long orderId);
    CustomerOrder get(Session session,long orderId);
    List<OrderLine> lines(Session session,long orderId);
    List<OrderHistory> history(Session session,long orderId);
    List<CustomerOrder> search(Session session,String number,Long customerId,OrderStatus status,int limit,int offset);
    List<OrderRegisterRow> register(Session session);
}
