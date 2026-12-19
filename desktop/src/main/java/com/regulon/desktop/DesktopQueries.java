package com.regulon.desktop;

import com.regulon.costing.domain.OrderCostSummary;
import com.regulon.orders.domain.CustomerOrder;
import com.regulon.orders.domain.OrderHistory;
import com.regulon.orders.domain.OrderStatus;
import com.regulon.production.domain.ProductionOrder;
import com.regulon.reporting.domain.OrderFulfillmentLine;
import com.regulon.reporting.domain.ProductionOverview;
import com.regulon.reporting.domain.FabricTrace;
import com.regulon.inventory.domain.MaterialUnit;
import com.regulon.security.domain.Session;
import com.regulon.shipment.domain.Shipment;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Presentation queries compose public service results; they never own transactions or JDBC. */
public final class DesktopQueries {
    public static final int PAGE_SIZE = 50;
    private final com.regulon.Workspace backend;

    public DesktopQueries(com.regulon.Workspace backend) { this.backend = Objects.requireNonNull(backend); }

    public record OrderRow(CustomerOrder order, String customer) { }
    public record Workspace(List<OrderRow> orders, long products, long activeOrders, long productions, long warehouses,
                            List<ProductionOverview> overviews, List<com.regulon.activity.domain.ActivityEvent> activity) {
        public Workspace { overviews = List.copyOf(overviews); activity = List.copyOf(activity); }
    }
    public Workspace workspace(Session session) {
        var orders = new ArrayList<OrderRow>();
        for (var order : all((l, o) -> backend.orders().search(session, null, null, null, l, o)))
            orders.add(new OrderRow(order, backend.customers().get(session, order.customerId()).name()));
        long active = orders.stream().filter(r -> r.order().status() != OrderStatus.CANCELLED && r.order().status() != OrderStatus.FULFILLED).count();
        var productionOrders = all((l, o) -> backend.production().list(session, l, o));
        var overviews = new ArrayList<ProductionOverview>();
        for (var production : productionOrders) overviews.add(backend.reports().productionOverview(session, production.id()));
        List<com.regulon.activity.domain.ActivityEvent> activity;
        try { activity = backend.history().list(session, null, null, 8, 0); }
        catch (RuntimeException notPermitted) { activity = List.of(); } // the feed is optional for roles without history access
        return new Workspace(List.copyOf(orders), all((l, o) -> backend.products().list(session, l, o)).size(), active,
                productionOrders.size(), all((l, o) -> backend.warehouses().list(session, l, o)).size(), overviews, activity);
    }
    public record LineRow(OrderFulfillmentLine line, long productId, String productCode, String product, String variant) { }
    public record OrderDetail(OrderRow row, List<LineRow> lines, OrderCostSummary costs,
                              List<Shipment> shipments, List<OrderHistory> history,
                              List<ProductionRow> productions, List<FabricTrace> traces, java.util.Map<Long, MaterialUnit> units) {
        public OrderDetail {
            lines = List.copyOf(lines); shipments = List.copyOf(shipments); history = List.copyOf(history);
            productions = List.copyOf(productions); traces = List.copyOf(traces);
            units = java.util.Map.copyOf(units);
        }
        public long ordered() { return lines.stream().mapToLong(l -> l.line().orderedQuantity()).sum(); }
        public long shipped() { return lines.stream().mapToLong(l -> l.line().shippedQuantity()).sum(); }
        public long remaining() { return lines.stream().mapToLong(l -> l.line().remainingQuantity()).sum(); }
        public long approved() { return productions.stream().mapToLong(p -> p.overview().qualityAccepted()).sum(); }
        public long rejected() { return productions.stream().mapToLong(p -> p.overview().qualityRejected()).sum(); }
        public long gross() { return traces.stream().filter(t -> units.get(t.materialId()) == MaterialUnit.METER).mapToLong(FabricTrace::grossQuantity).sum(); }
        public long waste() { return traces.stream().filter(t -> units.get(t.materialId()) == MaterialUnit.METER).mapToLong(FabricTrace::wasteQuantity).sum(); }
    }
    public record ProductionRow(ProductionOrder order, ProductionOverview overview) { }

    public List<OrderRow> orders(Session session, String term, OrderStatus status, int offset) {
        var rows = new ArrayList<OrderRow>();
        for (var order : backend.orders().search(session, term, null, status, PAGE_SIZE, offset)) {
            rows.add(new OrderRow(order, backend.customers().get(session, order.customerId()).name()));
        }
        return List.copyOf(rows);
    }

    public OrderDetail detail(Session session, long orderId) {
        var order = backend.orders().get(session, orderId);
        var lines = new ArrayList<LineRow>();
        // Fetch all pages: the totals must not silently omit the 101st variant.
        for (int offset = 0;; offset += 500) {
            var page = backend.reports().orderFulfillment(session, orderId, 500, offset);
            for (var line : page) {
                var variant = backend.products().getVariant(session, line.variantId());
                var product = backend.products().get(session, variant.productId());
                lines.add(new LineRow(line, product.id(), product.code(), product.name(), variant.color() + " / " + variant.size()));
            }
            if (page.size() < 500) break;
        }
        var shipments = new ArrayList<Shipment>();
        for (int offset = 0;; offset += 500) {
            var page = backend.shipments().list(session, orderId, 500, offset);
            shipments.addAll(page);
            if (page.size() < 500) break;
        }
        var lineIds = lines.stream().map(l -> l.line().orderLineId()).collect(java.util.stream.Collectors.toSet());
        var productions = new ArrayList<ProductionRow>();
        var traces = new ArrayList<FabricTrace>();
        for (var production : all((limit, offset) -> backend.production().list(session, limit, offset))) {
            if (!lineIds.contains(production.orderLineId())) continue;
            productions.add(new ProductionRow(production, backend.reports().productionOverview(session, production.id())));
            traces.addAll(all((limit, offset) -> backend.reports().fabricTrace(session, production.id(), limit, offset)));
        }
        var units = new java.util.HashMap<Long, MaterialUnit>();
        for (var trace : traces) if (!units.containsKey(trace.materialId())) units.put(trace.materialId(), backend.materials().get(session, trace.materialId()).unit());
        return new OrderDetail(new OrderRow(order, backend.customers().get(session, order.customerId()).name()),
                lines, backend.costing().orderSummary(session, orderId), shipments,
                backend.orders().history(session, orderId), productions, traces, units);
    }

    public List<ProductionRow> productions(Session session, int offset) {
        var rows = new ArrayList<ProductionRow>();
        for (var order : backend.production().list(session, PAGE_SIZE, offset)) {
            rows.add(new ProductionRow(order, backend.reports().productionOverview(session, order.id())));
        }
        return List.copyOf(rows);
    }

    static <T> List<T> all(java.util.function.BiFunction<Integer, Integer, List<T>> query) {
        var values = new ArrayList<T>();
        for (int offset = 0;; offset += 500) { var page = query.apply(500, offset); values.addAll(page); if (page.size() < 500) return List.copyOf(values); }
    }
}
