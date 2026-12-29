package com.regulon.production.application;

import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.materials.persistence.BomRepository;
import com.regulon.orders.domain.OrderStatus;
import com.regulon.orders.persistence.OrderRepository;
import com.regulon.production.domain.*;
import com.regulon.production.persistence.ProductionRepository;
import com.regulon.security.application.Authorization;
import com.regulon.security.domain.Permission;
import com.regulon.security.domain.Session;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import static com.regulon.masterdata.domain.MasterDataValidation.*;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

public final class ProductionService implements ProductionServiceApi {
    private final TransactionManager transactions;
    private final Authorization authorization;
    private final ProductionRepository production;
    private final OrderRepository orders;
    private final BomRepository boms;

    public ProductionService(TransactionManager transactions,Authorization authorization,ProductionRepository production,
                             OrderRepository orders,BomRepository boms) {
        this.transactions=Objects.requireNonNull(transactions); this.authorization=Objects.requireNonNull(authorization);
        this.production=Objects.requireNonNull(production); this.orders=Objects.requireNonNull(orders); this.boms=Objects.requireNonNull(boms);
    }

    public ProductionOrder create(Session session,String number,long orderLineId,long bomVersionId,long quantity,LocalDate start,LocalDate end) {
        String normalized=code(number); id(orderLineId); id(bomVersionId);
        if(quantity<1 || quantity>1_000_000_000L) invalid("Production quantity must be 1 to 1000000000 whole units");
        if(start==null || end==null || start.isAfter(end) || start.getYear()<1 || end.getYear()>9999) invalid("Planned dates must be a valid ordered date range in years 1 to 9999");
        return transactions.inTransaction(c -> createIn(c,authorization.require(c,session,Permission.MANAGE_PRODUCTION),normalized,orderLineId,bomVersionId,quantity,start,end));
    }

    // ------------------------------------------------------------------ planning board and one-click planning

    /** Open production orders with their order, customer, product and due date. */
    public List<BoardItem> board(Session session) {
        return transactions.inTransaction(c -> { authorization.require(c,session,Permission.READ_OPERATIONS); return production.board(c); });
    }

    public CapacitySettings capacity(Session session) {
        return transactions.inTransaction(c -> { authorization.require(c,session,Permission.READ_OPERATIONS); return production.capacity(c); });
    }

    public CapacitySettings saveCapacity(Session session,CapacitySettings settings) {
        Objects.requireNonNull(settings,"settings");
        return transactions.inTransaction(c -> {
            long actor=authorization.require(c,session,Permission.MANAGE_PRODUCTION);
            production.saveCapacity(c,settings);
            com.regulon.activity.persistence.ActivityRepository.record(c,actor,"Production","CAPACITY_SAVED","Sewing line",
                    settings.operators()+" operators, "+settings.minutesPerDay()+" min/day, "+settings.workdaysPerWeek()+" days/week");
            return production.capacity(c);
        });
    }

    /** What {@link #planOrder} would create, without saving. */
    public ProductionPlan previewPlan(Session session,long orderId,LocalDate start) {
        id(orderId); if(start==null) invalid("Start date is required");
        return transactions.inTransaction(c -> { authorization.require(c,session,Permission.READ_OPERATIONS); return plan(c,orderId,start); });
    }

    /**
     * Plans every unplanned order line in one step: latest recipe, remaining quantity, generated numbers, and dates from
     * sewing minutes and line capacity, chained back to back from {@code start}. Lines without a recipe are skipped.
     */
    public ProductionPlan planOrder(Session session,long orderId,LocalDate start) {
        id(orderId); if(start==null) invalid("Start date is required");
        return transactions.inTransaction(c -> {
            long actor=authorization.require(c,session,Permission.MANAGE_PRODUCTION);
            var plan=plan(c,orderId,start);
            if(plan.items().isEmpty()) rule("Nothing to plan: "+(plan.skipped().isEmpty()?"the order has no lines":String.join("; ",plan.skipped().entrySet().stream().map(e -> e.getKey()+" - "+e.getValue()).toList())));
            var created=new java.util.ArrayList<PlannedProduction>();
            for(var item:plan.items()) {
                var order=createIn(c,actor,item.productionNumber(),item.orderLineId(),item.bomVersionId(),item.quantity(),item.start(),item.end());
                created.add(new PlannedProduction(item.orderLineId(),item.variantId(),item.sku(),item.bomVersionId(),item.bomVersion(),item.quantity(),
                        item.start(),item.end(),item.workingDays(),item.samMilli(),order.productionNumber(),order.id()));
            }
            var head=orders.find(c,orderId).orElseThrow();
            com.regulon.activity.persistence.ActivityRepository.record(c,actor,"Production","ORDER_PLANNED",head.orderNumber(),created.size()+" production order(s)");
            return new ProductionPlan(orderId,created,plan.skipped());
        });
    }

    /** Suggested end date for planning {@code quantity} pieces of an order line from {@code start}. */
    public LocalDate suggestEnd(Session session,long orderLineId,long quantity,LocalDate start) {
        id(orderLineId); if(quantity<1) invalid("Quantity must be positive"); if(start==null) invalid("Start date is required");
        return transactions.inTransaction(c -> {
            authorization.require(c,session,Permission.READ_OPERATIONS);
            long product=production.productOfLine(c,orderLineId).orElseThrow(() -> missing("Order line"));
            var capacity=production.capacity(c);
            int days=ProductionCalendar.days(quantity,production.routingSam(c,product).orElse(null),production.efficiencyBp(c),capacity);
            return ProductionCalendar.end(start,days,capacity.workdaysPerWeek());
        });
    }

    private ProductionPlan plan(java.sql.Connection c,long orderId,LocalDate start) throws java.sql.SQLException {
        var order=orders.find(c,orderId).orElseThrow(() -> missing("Order"));
        if(!openForProduction(order.status())) rule("Only confirmed orders can be planned for production");
        var capacity=production.capacity(c); int efficiency=production.efficiencyBp(c);
        var items=new java.util.ArrayList<PlannedProduction>(); var skipped=new java.util.LinkedHashMap<String,String>();
        var cursor=ProductionCalendar.firstWorkday(start,capacity.workdaysPerWeek());
        for(var line:production.planningLines(c,orderId)) {
            long remaining=line.quantity()-line.planned();
            if(remaining<=0) { skipped.put(line.sku(),"Already planned"); continue; }
            var bom=production.latestBom(c,line.variantId());
            if(bom.isEmpty()) { skipped.put(line.sku(),"No recipe (BOM) for this variant"); continue; }
            Long sam=production.routingSam(c,line.productId()).orElse(null);
            int days=ProductionCalendar.days(remaining,sam,efficiency,capacity);
            var end=ProductionCalendar.end(cursor,days,capacity.workdaysPerWeek());
            items.add(new PlannedProduction(line.lineId(),line.variantId(),line.sku(),bom.get().id(),bom.get().version(),remaining,cursor,end,days,sam,
                    com.regulon.numbering.Numbering.next(c,com.regulon.numbering.DocumentType.PRODUCTION,items.size()),null));
            cursor=ProductionCalendar.nextWorkday(end,capacity.workdaysPerWeek());
        }
        return new ProductionPlan(orderId,items,skipped);
    }

    private ProductionOrder createIn(java.sql.Connection c,long actor,String normalized,long orderLineId,long bomVersionId,long quantity,LocalDate start,LocalDate end) throws java.sql.SQLException {
        {
            var line=orders.line(c,orderLineId).orElseThrow(() -> missing("Order line"));
            var order=orders.find(c,line.orderId()).orElseThrow(() -> missing("Order"));
            if(!openForProduction(order.status())) rule("Customer order is not open for production");
            var bom=boms.find(c,bomVersionId).orElseThrow(() -> missing("BOM version"));
            if(bom.variantId()!=line.variantId()) invalid("BOM variant does not match the order line");
            if(bom.components().isEmpty()) rule("Production requires a nonempty BOM");
            if(quantity>line.quantity()-production.plannedForLine(c,orderLineId)) rule("Production exceeds the unplanned order quantity");
            for(var component:bom.components()) {
                try { Math.multiplyExact(quantity,component.quantityPerUnit()); }
                catch(ArithmeticException overflow) { throw new RegulonException(ErrorCode.BUSINESS_RULE,"Production material requirements overflow",overflow); }
            }
            var created=production.insert(c,normalized,orderLineId,bomVersionId,quantity,start,end,actor);
            production.insertSnapshot(c,created.id(),bom.components());
            production.history(c,created.id(),null,ProductionStatus.PLANNED,actor);
            return created;
        }
    }

    public ProductionOrder start(Session session,long productionId) {
        id(productionId);
        return transactions.inTransaction(c -> startIn(c,authorization.require(c,session,Permission.MANAGE_PRODUCTION),productionId));
    }

    /** Starts a planned production inside the caller's transaction; the caller has authorized {@code actor}. */
    public ProductionOrder startIn(java.sql.Connection c,long actor,long productionId) throws java.sql.SQLException {
        var current=production.find(c,productionId).orElseThrow(() -> missing("Production order"));
        if(current.status()!=ProductionStatus.PLANNED) rule("Only planned production can be started");
        var line=orders.line(c,current.orderLineId()).orElseThrow(() -> missing("Order line"));
        var order=orders.find(c,line.orderId()).orElseThrow(() -> missing("Order"));
        if(!openForProduction(order.status())) rule("Customer order is not open for production");
        if(order.status()==OrderStatus.CONFIRMED) {
            orders.status(c,order.id(),OrderStatus.IN_PRODUCTION);
            orders.history(c,order.id(),OrderStatus.CONFIRMED,OrderStatus.IN_PRODUCTION,actor);
        }
        production.status(c,productionId,ProductionStatus.MATERIAL_PREPARATION);
        production.history(c,productionId,current.status(),ProductionStatus.MATERIAL_PREPARATION,actor);
        return production.find(c,productionId).orElseThrow(() -> missing("Production order"));
    }

    public ProductionOrder cancel(Session session,long productionId) {
        id(productionId);
        return transactions.inTransaction(c -> {
            long actor=authorization.require(c,session,Permission.MANAGE_PRODUCTION);
            var current=production.find(c,productionId).orElseThrow(() -> missing("Production order"));
            if(current.status()!=ProductionStatus.PLANNED) rule("Only unstarted planned production can be cancelled");
            production.status(c,productionId,ProductionStatus.CANCELLED);
            production.history(c,productionId,current.status(),ProductionStatus.CANCELLED,actor);
            return production.find(c,productionId).orElseThrow(() -> missing("Production order"));
        });
    }

    public ProductionOrder get(Session session,long id) {
        com.regulon.masterdata.domain.MasterDataValidation.id(id);
        return transactions.inTransaction(c -> { authorization.require(c,session,Permission.READ_OPERATIONS); return production.find(c,id).orElseThrow(() -> missing("Production order")); });
    }

    public List<ProductionOrder> list(Session session) { return list(session,100,0); }
    public List<ProductionOrder> list(Session session,int limit,int offset) {
        page(limit,offset); return transactions.inTransaction(c -> { authorization.require(c,session,Permission.READ_OPERATIONS); return production.list(c,limit,offset); });
    }

    public List<ProductionMaterial> materials(Session session,long id) {
        com.regulon.masterdata.domain.MasterDataValidation.id(id);
        return transactions.inTransaction(c -> { authorization.require(c,session,Permission.READ_OPERATIONS); production.find(c,id).orElseThrow(() -> missing("Production order")); return production.snapshot(c,id); });
    }

    public List<ProductionHistory> history(Session session,long id) {
        com.regulon.masterdata.domain.MasterDataValidation.id(id);
        return transactions.inTransaction(c -> { authorization.require(c,session,Permission.READ_OPERATIONS); production.find(c,id).orElseThrow(() -> missing("Production order")); return production.history(c,id); });
    }

    public ProductionWip wip(Session session,long id) {
        com.regulon.masterdata.domain.MasterDataValidation.id(id);
        return transactions.inTransaction(c -> { authorization.require(c,session,Permission.READ_OPERATIONS); var order=production.find(c,id).orElseThrow(() -> missing("Production order")); return production.wip(c,order); });
    }

    private static void rule(String message) { throw new RegulonException(ErrorCode.BUSINESS_RULE,message); }
    private static boolean openForProduction(OrderStatus status) {
        return status==OrderStatus.CONFIRMED || status==OrderStatus.IN_PRODUCTION || status==OrderStatus.PARTIALLY_FULFILLED;
    }
}
