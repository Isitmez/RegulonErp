package com.regulon.materials.application;

import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.inventory.persistence.WarehouseRepository;
import com.regulon.materials.domain.MaterialRequirement;
import com.regulon.materials.domain.OrderRequirement;
import com.regulon.materials.domain.RequirementsOverview;
import com.regulon.materials.persistence.BomRepository;
import com.regulon.materials.persistence.RequirementsRepository;
import com.regulon.orders.domain.OrderStatus;
import com.regulon.orders.persistence.OrderRepository;
import com.regulon.security.application.Authorization;
import com.regulon.security.domain.Permission;
import com.regulon.security.domain.Session;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import static com.regulon.masterdata.domain.MasterDataValidation.*;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

public final class MaterialRequirementsService implements MaterialRequirementsServiceApi {
    private final TransactionManager transactions;
    private final Authorization authorization;
    private final OrderRepository orders;
    private final BomRepository boms;
    private final RequirementsRepository stock;
    private final WarehouseRepository warehouses;
    private final com.regulon.purchasing.persistence.PurchasePlanningRepository planning;

    public MaterialRequirementsService(TransactionManager transactions,Authorization authorization,OrderRepository orders,
                                       BomRepository boms,RequirementsRepository stock,WarehouseRepository warehouses,
                                       com.regulon.purchasing.persistence.PurchasePlanningRepository planning) {
        this.transactions=Objects.requireNonNull(transactions); this.authorization=Objects.requireNonNull(authorization);
        this.orders=Objects.requireNonNull(orders); this.boms=Objects.requireNonNull(boms); this.stock=Objects.requireNonNull(stock);
        this.warehouses=Objects.requireNonNull(warehouses); this.planning=Objects.requireNonNull(planning);
    }

    // ------------------------------------------------------------------ open orders, covered in priority order

    /** Every open order's remaining need and every material's shortage, covered by due date (see {@link RequirementsOverview}). */
    public RequirementsOverview overview(Session session) {
        return transactions.inTransaction(c -> {
            authorization.require(c,session,Permission.READ_OPERATIONS);
            var result=compute(c,null,Map.of());
            return new RequirementsOverview(result.orders(),result.materials());
        });
    }

    /**
     * One open order in detail. {@code recipes} (order line id → recipe version) replaces the latest recipe for that
     * line's unplanned pieces; other orders keep their priority, so the coverage shown is what is left for this order.
     */
    public OrderRequirement order(Session session,long orderId,Map<Long,Long> recipes) {
        id(orderId);
        var chosen=new java.util.HashMap<Long,Long>();
        if(recipes!=null) for(var e:recipes.entrySet()) { if(e.getKey()==null || e.getValue()==null) invalid("Recipe choices are required"); chosen.put(id(e.getKey()),id(e.getValue())); }
        return transactions.inTransaction(c -> {
            authorization.require(c,session,Permission.READ_OPERATIONS);
            var result=compute(c,orderId,chosen);
            var detail=result.details().get(orderId);
            if(detail==null) throw new RegulonException(ErrorCode.BUSINESS_RULE,"Only open orders with lines have material requirements");
            return detail;
        });
    }

    private record Computation(List<RequirementsOverview.OrderNeed> orders,Map<Long,OrderRequirement> details,List<RequirementsOverview.MaterialNeed> materials) { }

    private record Pools(Map<Long,Long> stockLeft,Map<Long,Long> ordersLeft,Map<Long,Long> initialStock,Map<Long,Long> initialOrders,Map<String,Long> customerLeft) {
        Pools() { this(new java.util.HashMap<>(),new java.util.HashMap<>(),new java.util.HashMap<>(),new java.util.HashMap<>(),new java.util.HashMap<>()); }
    }

    private Computation compute(java.sql.Connection c,Long focus,Map<Long,Long> recipes) throws java.sql.SQLException {
        try {
            var infos=stock.materials(c);
            var supplied=planning.customerSupplied(c);
            var pools=new Pools();
            var totalNeed=new java.util.LinkedHashMap<Long,Long>(); var totalShort=new java.util.HashMap<Long,Long>();
            var firstShort=new java.util.HashMap<Long,java.time.LocalDate>(); var shortOrders=new java.util.HashMap<Long,List<String>>();
            var suppliers=new java.util.HashMap<Long,java.util.Optional<com.regulon.purchasing.persistence.PurchasePlanningRepository.LastPurchase>>();
            var needs=new ArrayList<RequirementsOverview.OrderNeed>(); var details=new java.util.LinkedHashMap<Long,OrderRequirement>();
            for(var order:stock.openOrders(c)) {
                var rows=stock.lines(c,order.id());
                if(rows.isEmpty()) continue;
                var need=new java.util.LinkedHashMap<Long,Long>(); var lines=new ArrayList<OrderRequirement.Line>();
                int missing=0; long pieces=0;
                for(var row:rows) {
                    pieces=Math.addExact(pieces,Math.max(0,row.quantity()-row.cut()));
                    for(var produced:stock.productionNeed(c,row.id()).entrySet()) need.merge(produced.getKey(),produced.getValue(),Math::addExact);
                    var options=stock.options(c,row.variantId());
                    long unplanned=Math.max(0,row.quantity()-row.planned());
                    Long bom=null; String version=null; boolean missingRecipe=false;
                    if(unplanned>0) {
                        Long choice=focus!=null && focus==order.id() ? recipes.get(row.id()) : null;
                        if(choice!=null) { long wanted=choice; if(options.stream().noneMatch(o -> o.id()==wanted)) invalid("The chosen recipe does not belong to "+row.sku()); }
                        if(choice==null && !options.isEmpty()) choice=options.getLast().id();
                        if(choice==null) { missingRecipe=true; missing++; }
                        else {
                            bom=choice; long picked=choice;
                            version=options.stream().filter(o -> o.id()==picked).findFirst().orElseThrow().version();
                            for(var component:stock.components(c,picked).entrySet())
                                need.merge(component.getKey(),Math.multiplyExact(component.getValue(),unplanned),Math::addExact);
                        }
                    }
                    lines.add(new OrderRequirement.Line(row.id(),row.variantId(),row.sku(),row.productId(),row.productCode(),row.productName(),row.size(),row.colour(),
                            row.quantity(),row.planned(),row.cut(),bom,version,missingRecipe,options));
                }
                var materials=new ArrayList<OrderRequirement.Material>(); int shortCount=0; long shortValue=0;
                for(var entry:need.entrySet()) {
                    long material=entry.getKey(), quantity=entry.getValue();
                    if(quantity<=0) continue;
                    var info=infos.get(material);
                    if(supplied.contains(order.customerId()+":"+material)) {
                        String key=order.customerId()+":"+material;
                        if(!pools.customerLeft().containsKey(key)) pools.customerLeft().put(key,Math.max(0,stock.customerAvailable(c,material,order.customerId())));
                        long pool=pools.customerLeft().get(key), take=Math.min(quantity,pool);
                        pools.customerLeft().put(key,pool-take);
                        if(quantity-take>0) shortCount++;
                        materials.add(new OrderRequirement.Material(material,info.code(),info.name(),info.unit(),quantity,take,0,quantity-take,info.unitCostMinor(),true,null,order.customer()));
                        continue;
                    }
                    if(!pools.stockLeft().containsKey(material)) {
                        long free=Math.max(0,planning.available(c,material)), incoming=Math.max(0,planning.onOrder(c,material));
                        pools.stockLeft().put(material,free); pools.initialStock().put(material,free);
                        pools.ordersLeft().put(material,incoming); pools.initialOrders().put(material,incoming);
                    }
                    long fromStock=Math.min(quantity,pools.stockLeft().get(material)); pools.stockLeft().merge(material,-fromStock,Long::sum);
                    long fromOrders=Math.min(quantity-fromStock,pools.ordersLeft().get(material)); pools.ordersLeft().merge(material,-fromOrders,Long::sum);
                    long shortage=quantity-fromStock-fromOrders;
                    if(!suppliers.containsKey(material)) suppliers.put(material,planning.lastPurchase(c,material));
                    var last=suppliers.get(material);
                    var line=new OrderRequirement.Material(material,info.code(),info.name(),info.unit(),quantity,fromStock,fromOrders,shortage,info.unitCostMinor(),false,
                            last.map(com.regulon.purchasing.persistence.PurchasePlanningRepository.LastPurchase::supplierId).orElse(null),
                            last.map(com.regulon.purchasing.persistence.PurchasePlanningRepository.LastPurchase::supplier).orElse(null));
                    materials.add(line);
                    totalNeed.merge(material,quantity,Math::addExact); totalShort.merge(material,shortage,Math::addExact);
                    if(shortage>0) {
                        shortCount++;
                        if(line.shortageValueMinor()!=null) shortValue=Math.addExact(shortValue,line.shortageValueMinor());
                        shortOrders.computeIfAbsent(material,k -> new ArrayList<>()).add(order.number());
                        if(order.due()!=null) firstShort.merge(material,order.due(),(a,b) -> a.isBefore(b)?a:b);
                    }
                }
                materials.sort(java.util.Comparator.comparing((OrderRequirement.Material m) -> m.shortage()==0).thenComparing(OrderRequirement.Material::code));
                int coverage=materials.isEmpty()?10_000:(int)Math.round((materials.size()-shortCount)*10_000.0/materials.size());
                var head=new RequirementsOverview.OrderNeed(order.id(),order.number(),order.customer(),order.status(),order.due(),pieces,rows.size(),missing,
                        materials.size(),shortCount,shortValue,coverage);
                details.put(order.id(),new OrderRequirement(head,lines,materials));
                if(!materials.isEmpty() || missing>0) needs.add(head);
            }
            var materials=new ArrayList<RequirementsOverview.MaterialNeed>();
            for(var entry:totalNeed.entrySet()) {
                long material=entry.getKey(); var info=infos.get(material); long shortage=totalShort.getOrDefault(material,0L);
                var last=suppliers.get(material);
                Long value=info.unitCostMinor()==null||shortage==0?null:com.regulon.costing.domain.MinorMoney.materialCost(shortage,info.unitCostMinor());
                materials.add(new RequirementsOverview.MaterialNeed(material,info.code(),info.name(),info.unit(),entry.getValue(),pools.initialStock().get(material),
                        pools.initialOrders().get(material),shortage,info.unitCostMinor(),value,firstShort.get(material),shortOrders.getOrDefault(material,List.of()),
                        last.map(com.regulon.purchasing.persistence.PurchasePlanningRepository.LastPurchase::supplierId).orElse(null),
                        last.map(com.regulon.purchasing.persistence.PurchasePlanningRepository.LastPurchase::supplier).orElse(null)));
            }
            materials.sort(java.util.Comparator.comparing((RequirementsOverview.MaterialNeed m) -> m.shortage()==0).thenComparing(RequirementsOverview.MaterialNeed::code));
            return new Computation(needs,details,materials);
        } catch(ArithmeticException overflow) {
            throw new RegulonException(ErrorCode.BUSINESS_RULE,"Material requirement exceeds the supported integer range",overflow);
        }
    }

    public List<MaterialRequirement> calculate(Session session,long orderId,Map<Long,Long> lineBomVersions,long warehouseId) {
        id(orderId); id(warehouseId);
        if(lineBomVersions==null || lineBomVersions.entrySet().stream().anyMatch(e -> e.getKey()==null || e.getValue()==null)) invalid("A BOM selection is required for every order line");
        Map<Long,Long> selected=Map.copyOf(lineBomVersions);
        selected.forEach((line,bom) -> {id(line); id(bom);});
        return transactions.inTransaction(c -> {
            authorization.require(c,session,Permission.READ_OPERATIONS);
            var order=orders.find(c,orderId).orElseThrow(() -> missing("Order"));
            if(order.status()==OrderStatus.CANCELLED) throw new RegulonException(ErrorCode.BUSINESS_RULE,"Cannot plan a cancelled order");
            warehouses.find(c,warehouseId).orElseThrow(() -> missing("Warehouse"));
            var lines=orders.lines(c,orderId); var lineIds=new HashSet<Long>(); lines.forEach(line -> lineIds.add(line.id()));
            if(lines.isEmpty() || !lineIds.equals(selected.keySet())) invalid("BOM selections must cover exactly the order's nonempty line set");
            try {
                Map<Long,Long> required=new TreeMap<>();
                for(var line:lines) {
                    var version=boms.find(c,selected.get(line.id())).orElseThrow(() -> missing("BOM version"));
                    if(version.variantId()!=line.variantId()) invalid("BOM variant does not match the order line");
                    for(var component:version.components()) {
                        long quantity=Math.multiplyExact(line.quantity(),component.quantityPerUnit());
                        required.merge(component.materialId(),quantity,Math::addExact);
                    }
                }
                List<MaterialRequirement> result=new ArrayList<>();
                for(var entry:required.entrySet()) {
                    long available=stock.available(c,entry.getKey(),warehouseId);
                    long shortage=available>=entry.getValue()?0:Math.subtractExact(entry.getValue(),available);
                    result.add(new MaterialRequirement(entry.getKey(),entry.getValue(),available,shortage));
                }
                return List.copyOf(result);
            } catch(ArithmeticException overflow) {
                throw new RegulonException(ErrorCode.BUSINESS_RULE,"Material requirement exceeds the supported integer range",overflow);
            }
        });
    }
}
