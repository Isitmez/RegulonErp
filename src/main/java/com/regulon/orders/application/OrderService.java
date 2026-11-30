package com.regulon.orders.application;

import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.customers.persistence.CustomerRepository;
import com.regulon.orders.domain.*;
import com.regulon.orders.persistence.OrderRepository;
import com.regulon.pricing.application.PricingEngine;
import com.regulon.products.persistence.ProductVariantRepository;
import com.regulon.security.application.Authorization;
import com.regulon.security.domain.Permission;
import com.regulon.security.domain.Session;
import static com.regulon.activity.persistence.ActivityRepository.record;
import java.util.List;
import java.util.Objects;
import static com.regulon.masterdata.domain.MasterDataValidation.*;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

public final class OrderService {
    private final TransactionManager transactions;
    private final Authorization authorization;
    private final OrderRepository orders;
    private final CustomerRepository customers;
    private final ProductVariantRepository variants;
    private final PricingEngine pricing;

    public OrderService(TransactionManager transactions, Authorization authorization, OrderRepository orders,
                        CustomerRepository customers, ProductVariantRepository variants, PricingEngine pricing) {
        this.transactions=Objects.requireNonNull(transactions); this.authorization=Objects.requireNonNull(authorization);
        this.orders=Objects.requireNonNull(orders); this.customers=Objects.requireNonNull(customers); this.variants=Objects.requireNonNull(variants);
        this.pricing=Objects.requireNonNull(pricing);
    }

    public CustomerOrder create(Session session, String orderNumber, long customerId) {
        String number=code(orderNumber); id(customerId);
        return transactions.inTransaction(c -> {
            long actor=authorization.require(c,session,Permission.MANAGE_ORDERS);
            customers.find(c,customerId).orElseThrow(() -> missing("Customer"));
            CustomerOrder order=orders.insert(c,number,customerId,actor);
            orders.history(c,order.id(),null,OrderStatus.DRAFT,actor); return order;
        });
    }

    public OrderLine addLine(Session session, long orderId, long variantId, long quantity) {
        id(orderId); id(variantId); new OrderLine(0,orderId,variantId,quantity);
        return transactions.inTransaction(c -> {
            long actor=authorization.require(c,session,Permission.MANAGE_ORDERS);
            CustomerOrder order=orders.find(c,orderId).orElseThrow(() -> missing("Order")); draft(order);
            variants.find(c,variantId).orElseThrow(() -> missing("Product variant"));
            OrderLine line=orders.insertLine(c,orderId,variantId,quantity); pricing.repriceOrder(c,orderId);
            orders.history(c,orderId,OrderStatus.DRAFT,OrderStatus.DRAFT,actor);record(c,actor,"Orders","LINE_ADDED",order.orderNumber(),"Line #"+line.id()+"; variant #"+variantId+"; quantity "+quantity); return line;
        });
    }

    public OrderLine updateLine(Session session, long lineId, long quantity) {
        id(lineId); new OrderLine(0,0,0,quantity);
        return transactions.inTransaction(c -> {
            long actor=authorization.require(c,session,Permission.MANAGE_ORDERS);
            OrderLine old=orders.line(c,lineId).orElseThrow(() -> missing("Order line"));
            draft(orders.find(c,old.orderId()).orElseThrow(() -> missing("Order")));
            OrderLine result=orders.updateLine(c,new OrderLine(old.id(),old.orderId(),old.variantId(),quantity)); pricing.repriceOrder(c,old.orderId());
            orders.history(c,old.orderId(),OrderStatus.DRAFT,OrderStatus.DRAFT,actor);record(c,actor,"Orders","LINE_UPDATED","Order #"+old.orderId(),"Line #"+lineId+"; quantity "+old.quantity()+" -> "+quantity); return result;
        });
    }

    public void removeLine(Session session, long lineId) {
        id(lineId);
        transactions.inTransaction(c -> {
            long actor=authorization.require(c,session,Permission.MANAGE_ORDERS);
            OrderLine line=orders.line(c,lineId).orElseThrow(() -> missing("Order line"));
            draft(orders.find(c,line.orderId()).orElseThrow(() -> missing("Order")));
            pricing.forgetLine(c,lineId); orders.removeLine(c,lineId); pricing.repriceOrder(c,line.orderId()); orders.history(c,line.orderId(),OrderStatus.DRAFT,OrderStatus.DRAFT,actor);record(c,actor,"Orders","LINE_REMOVED","Order #"+line.orderId(),"Line #"+lineId+"; quantity "+line.quantity()); return null;
        });
    }

    public CustomerOrder confirm(Session session,long orderId) { return transition(session,orderId,OrderStatus.CONFIRMED); }
    public CustomerOrder cancel(Session session,long orderId) { return transition(session,orderId,OrderStatus.CANCELLED); }

    private CustomerOrder transition(Session session,long orderId,OrderStatus next) {
        id(orderId);
        return transactions.inTransaction(c -> {
            long actor=authorization.require(c,session,Permission.MANAGE_ORDERS);
            CustomerOrder order=orders.find(c,orderId).orElseThrow(() -> missing("Order"));
            if (!order.status().canManuallyTransitionTo(next)) rule("Invalid order status transition");
            if (next==OrderStatus.CONFIRMED && orders.lines(c,orderId).isEmpty()) rule("An empty order cannot be confirmed");
            if (next==OrderStatus.CONFIRMED) pricing.lockOrder(c,orderId);
            orders.status(c,orderId,next); orders.history(c,orderId,order.status(),next,actor);
            return orders.find(c,orderId).orElseThrow(() -> missing("Order"));
        });
    }

    public CustomerOrder get(Session session,long orderId) {
        id(orderId); return transactions.inTransaction(c -> {
            authorization.require(c,session,Permission.READ_OPERATIONS);
            return orders.find(c,orderId).orElseThrow(() -> missing("Order"));
        });
    }

    public List<OrderLine> lines(Session session,long orderId) {
        id(orderId); return transactions.inTransaction(c -> {
            authorization.require(c,session,Permission.READ_OPERATIONS);
            orders.find(c,orderId).orElseThrow(() -> missing("Order")); return orders.lines(c,orderId);
        });
    }

    public List<OrderHistory> history(Session session,long orderId) {
        id(orderId); return transactions.inTransaction(c -> {
            authorization.require(c,session,Permission.READ_OPERATIONS);
            orders.find(c,orderId).orElseThrow(() -> missing("Order")); return orders.history(c,orderId);
        });
    }

    public List<CustomerOrder> search(Session session,String number,Long customerId,OrderStatus status,int limit,int offset) {
        page(limit,offset); String term=optional(number,"Order number search",64); if (customerId!=null) id(customerId);
        return transactions.inTransaction(c -> {
            authorization.require(c,session,Permission.READ_OPERATIONS); return orders.search(c,term,customerId,status,limit,offset);
        });
    }

    private static void draft(CustomerOrder order) { if (order.status()!=OrderStatus.DRAFT) rule("Only draft order lines can be changed"); }
    private static void rule(String message) { throw new RegulonException(ErrorCode.BUSINESS_RULE,message); }
}
