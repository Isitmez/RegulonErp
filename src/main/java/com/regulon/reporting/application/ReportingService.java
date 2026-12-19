package com.regulon.reporting.application;

import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.reporting.domain.*;
import com.regulon.reporting.persistence.ReportingRepository;
import com.regulon.security.application.Authorization;
import com.regulon.security.domain.Permission;
import com.regulon.security.domain.Session;
import java.util.List;
import java.util.Objects;
import static com.regulon.masterdata.domain.MasterDataValidation.*;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

public final class ReportingService implements ReportingServiceApi {
    private final TransactionManager transactions;
    private final Authorization authorization;
    private final ReportingRepository reports;
    private final com.regulon.reporting.persistence.AnalyticsRepository analytics;
    public ReportingService(TransactionManager transactions,Authorization authorization,ReportingRepository reports,
                            com.regulon.reporting.persistence.AnalyticsRepository analytics) {
        this.transactions=Objects.requireNonNull(transactions);this.authorization=Objects.requireNonNull(authorization);
        this.reports=Objects.requireNonNull(reports);this.analytics=Objects.requireNonNull(analytics);
    }

    // ------------------------------------------------------------------ period reports

    /** Shop floor and delivery figures of a period, per chart bucket and per product. */
    public com.regulon.reporting.domain.OperationsReport operationsReport(Session session,java.time.LocalDate from,java.time.LocalDate to) {
        period(from,to);
        return transactions.inTransaction(c->{
            authorization.require(c,session,Permission.READ_OPERATIONS);
            var buckets=com.regulon.reporting.domain.ReportPeriods.buckets(from,to);
            long[][] points=new long[buckets.size()][5];
            var products=new java.util.LinkedHashMap<Long,long[]>(); var names=new java.util.HashMap<Long,String[]>();
            long cut=0,sewn=0,approved=0,qualityRejected=0,sewingRejected=0,shipped=0;
            java.util.function.BiConsumer<com.regulon.reporting.persistence.AnalyticsRepository.Row,long[]> add=(row,values)->{
                names.putIfAbsent(row.productId(),new String[]{row.code(),row.name()});
                var totals=products.computeIfAbsent(row.productId(),k->new long[5]);
                int index=com.regulon.reporting.domain.ReportPeriods.index(buckets,row.date());
                for(int i=0;i<5;i++) { totals[i]+=values[i]; if(index>=0) points[index][i]+=values[i]; }
            };
            for(var row:analytics.cut(c,from,to)) { cut+=row.a(); add.accept(row,new long[]{row.a(),0,0,0,0}); }
            for(var row:analytics.sewn(c,from,to)) { sewn+=row.a(); sewingRejected+=row.b(); add.accept(row,new long[]{0,row.a(),0,row.b(),0}); }
            for(var row:analytics.quality(c,from,to)) { approved+=row.a(); qualityRejected+=row.b(); add.accept(row,new long[]{0,0,row.a(),row.b(),0}); }
            for(var row:analytics.shipped(c,from,to)) { shipped+=row.a(); add.accept(row,new long[]{0,0,0,0,row.a()}); }
            var trend=new java.util.ArrayList<com.regulon.reporting.domain.OperationsReport.Point>();
            for(int i=0;i<buckets.size();i++) { var b=buckets.get(i); var p=points[i];
                trend.add(new com.regulon.reporting.domain.OperationsReport.Point(b.label(),b.start(),b.end(),p[0],p[1],p[2],p[3],p[4])); }
            var byProduct=new java.util.ArrayList<com.regulon.reporting.domain.OperationsReport.Product>();
            products.forEach((id,v)->byProduct.add(new com.regulon.reporting.domain.OperationsReport.Product(id,names.get(id)[0],names.get(id)[1],v[0],v[1],v[2],v[3],v[4])));
            byProduct.sort(java.util.Comparator.comparingLong((com.regulon.reporting.domain.OperationsReport.Product p)->p.cut()+p.sewn()+p.approved()).reversed());
            long[] waste=analytics.waste(c,from,to);
            int onTime=0,late=0; var lateShipments=new java.util.ArrayList<com.regulon.reporting.domain.OperationsReport.LateShipment>();
            for(var d:analytics.dispatches(c,from,to)) {
                if(d.due()==null) continue;
                if(d.dispatched().isAfter(d.due())) { late++; lateShipments.add(new com.regulon.reporting.domain.OperationsReport.LateShipment(d.shipmentNumber(),d.orderNumber(),d.customer(),d.due(),d.dispatched(),d.pieces())); }
                else onTime++;
            }
            Integer fpy=approved+qualityRejected==0?null:(int)Math.round(approved*10_000.0/(approved+qualityRejected));
            Integer wasteBp=waste[1]==0?null:(int)Math.round(waste[0]*10_000.0/waste[1]);
            return new com.regulon.reporting.domain.OperationsReport(from,to,cut,sewn,approved,qualityRejected,sewingRejected,fpy,wasteBp,shipped,onTime,late,trend,byProduct,lateShipments);
        });
    }

    /** Stock value per category now, material receipts and consumption of the period, and lots idle for {@code slowDays} days. */
    public com.regulon.reporting.domain.InventoryReport inventoryReport(Session session,java.time.LocalDate from,java.time.LocalDate to,int slowDays) {
        period(from,to);
        if(slowDays<1 || slowDays>3650) com.regulon.masterdata.domain.MasterDataValidation.invalid("Idle days must be 1 to 3650");
        return transactions.inTransaction(c->{
            authorization.require(c,session,Permission.READ_OPERATIONS);
            var categories=new java.util.TreeMap<String,long[]>(); long stock=0;
            for(var row:analytics.companyStock(c)) {
                if(row.onHand()<=0) continue;
                String name=row.category()==null?"Uncategorised":label(row.category());
                long value=row.unitCostMinor()==null?0:com.regulon.costing.domain.MinorMoney.materialCost(row.onHand(),row.unitCostMinor());
                var entry=categories.computeIfAbsent(name,k->new long[2]); entry[0]+=value; entry[1]++; stock+=value;
            }
            var categoryList=new java.util.ArrayList<com.regulon.reporting.domain.InventoryReport.Category>();
            categories.forEach((name,v)->categoryList.add(new com.regulon.reporting.domain.InventoryReport.Category(name,v[0],(int)v[1])));
            categoryList.sort(java.util.Comparator.comparingLong(com.regulon.reporting.domain.InventoryReport.Category::valueMinor).reversed());
            long received=0,consumed=0,adjusted=0; var flows=new java.util.ArrayList<com.regulon.reporting.domain.InventoryReport.Flow>();
            for(var f:analytics.flows(c,from,to)) {
                Long rv=value(f.received(),f.unitCostMinor()), cv=value(f.consumed(),f.unitCostMinor());
                if(rv!=null) received+=rv; if(cv!=null) consumed+=cv;
                if(f.unitCostMinor()!=null && f.adjusted()!=0) adjusted+=Long.signum(f.adjusted())*com.regulon.costing.domain.MinorMoney.materialCost(Math.abs(f.adjusted()),f.unitCostMinor());
                flows.add(new com.regulon.reporting.domain.InventoryReport.Flow(f.materialId(),f.code(),f.name(),f.unit(),f.received(),f.consumed(),f.adjusted(),rv,cv));
            }
            flows.sort(java.util.Comparator.comparingLong((com.regulon.reporting.domain.InventoryReport.Flow f)->f.consumedValueMinor()==null?0:f.consumedValueMinor()).reversed());
            var now=java.time.Instant.now(); var slow=new java.util.ArrayList<com.regulon.reporting.domain.InventoryReport.SlowLot>();
            for(var lot:analytics.idleLots(c,slowDays)) {
                int idle=lot.lastMovement()==null?slowDays:(int)java.time.Duration.between(java.time.Instant.parse(lot.lastMovement()),now).toDays();
                slow.add(new com.regulon.reporting.domain.InventoryReport.SlowLot(lot.materialCode(),lot.materialName(),lot.unit(),lot.lotCode(),lot.rollCode(),lot.warehouse(),
                        lot.quantity(),value(lot.quantity(),lot.unitCostMinor()),idle));
            }
            return new com.regulon.reporting.domain.InventoryReport(from,to,stock,received,consumed,adjusted,slowDays,categoryList,flows,slow);
        });
    }

    /** Where lots and rolls went: cutting consumption matching a lot, roll, material, work order or order code (blank = latest). */
    public List<com.regulon.reporting.domain.LotUsage> lotUsage(Session session,String search) {
        String term=search==null?"":search.strip();
        if(term.length()>64) com.regulon.masterdata.domain.MasterDataValidation.invalid("Search text is too long");
        String like="%"+term.replace("\\","\\\\").replace("%","").replace("_","")+"%";
        return transactions.inTransaction(c->{ authorization.require(c,session,Permission.READ_OPERATIONS); return analytics.lotUsage(c,like,300); });
    }

    private static void period(java.time.LocalDate from,java.time.LocalDate to) {
        if(from==null || to==null || to.isBefore(from) || to.toEpochDay()-from.toEpochDay()>3660) com.regulon.masterdata.domain.MasterDataValidation.invalid("Choose a valid period of up to ten years");
    }
    private static Long value(long quantity,Long unitCost) { return unitCost==null||quantity<=0?null:com.regulon.costing.domain.MinorMoney.materialCost(quantity,unitCost); }
    private static String label(String category) { String words=category.replace('_',' ').toLowerCase(java.util.Locale.ROOT); return Character.toUpperCase(words.charAt(0))+words.substring(1); }
    public List<OrderFulfillmentLine> orderFulfillment(Session session,long orderId){return orderFulfillment(session,orderId,100,0);}
    public List<OrderFulfillmentLine> orderFulfillment(Session session,long orderId,int limit,int offset) {
        id(orderId);page(limit,offset);return transactions.inTransaction(connection->{
            authorization.require(connection,session,Permission.READ_OPERATIONS);
            if(!reports.orderExists(connection,orderId))throw missing("Order");
            return reports.orderFulfillment(connection,orderId,limit,offset);
        });
    }
    public ProductionOverview productionOverview(Session session,long productionId) {
        id(productionId);return transactions.inTransaction(connection->{
            authorization.require(connection,session,Permission.READ_OPERATIONS);
            return reports.productionOverview(connection,productionId).orElseThrow(()->missing("Production order"));
        });
    }
    public List<InventoryBalance> inventoryBalances(Session session,long warehouseId){return inventoryBalances(session,warehouseId,100,0);}
    public List<InventoryBalance> inventoryBalances(Session session,long warehouseId,int limit,int offset) {
        id(warehouseId);page(limit,offset);return transactions.inTransaction(connection->{
            authorization.require(connection,session,Permission.READ_OPERATIONS);
            if(!reports.warehouseExists(connection,warehouseId))throw missing("Warehouse");
            return reports.inventoryBalances(connection,warehouseId,limit,offset);
        });
    }
    public List<FabricTrace> fabricTrace(Session session,long productionId){return fabricTrace(session,productionId,100,0);}
    public List<FabricTrace> fabricTrace(Session session,long productionId,int limit,int offset) {
        id(productionId);page(limit,offset);return transactions.inTransaction(connection->{
            authorization.require(connection,session,Permission.READ_OPERATIONS);
            if(!reports.productionExists(connection,productionId))throw missing("Production order");
            return reports.fabricTrace(connection,productionId,limit,offset);
        });
    }
    public List<SecurityAuditEvent> securityAudit(Session session,int limit,int offset) {
        page(limit,offset);return transactions.inTransaction(connection->{
            authorization.require(connection,session,Permission.MANAGE_USERS);
            return reports.securityAudit(connection,limit,offset);
        });
    }
}
