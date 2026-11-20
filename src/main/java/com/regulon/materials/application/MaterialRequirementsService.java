package com.regulon.materials.application;

import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.inventory.domain.MaterialUnit;
import com.regulon.inventory.persistence.WarehouseRepository;
import com.regulon.materials.domain.MaterialRequirement;
import com.regulon.materials.persistence.BomRepository;
import com.regulon.materials.persistence.RequirementsRepository;
import com.regulon.orders.domain.OrderStatus;
import com.regulon.orders.persistence.OrderRepository;
import com.regulon.purchasing.domain.PurchaseOrder;
import com.regulon.purchasing.domain.PurchaseValidation;
import com.regulon.purchasing.persistence.PurchaseRepository;
import com.regulon.security.application.Authorization;
import com.regulon.security.domain.Permission;
import com.regulon.security.domain.Session;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import static com.regulon.activity.persistence.ActivityRepository.record;
import static com.regulon.masterdata.domain.MasterDataValidation.*;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

public final class MaterialRequirementsService {
    private final TransactionManager transactions;
    private final Authorization authorization;
    private final OrderRepository orders;
    private final BomRepository boms;
    private final RequirementsRepository stock;
    private final WarehouseRepository warehouses;
    private final PurchaseRepository purchases;

    public MaterialRequirementsService(TransactionManager transactions,Authorization authorization,OrderRepository orders,
                                       BomRepository boms,RequirementsRepository stock,WarehouseRepository warehouses) {
        this(transactions,authorization,orders,boms,stock,warehouses,new PurchaseRepository());
    }

    public MaterialRequirementsService(TransactionManager transactions,Authorization authorization,OrderRepository orders,
                                       BomRepository boms,RequirementsRepository stock,WarehouseRepository warehouses,
                                       PurchaseRepository purchases) {
        this.transactions=Objects.requireNonNull(transactions); this.authorization=Objects.requireNonNull(authorization);
        this.orders=Objects.requireNonNull(orders); this.boms=Objects.requireNonNull(boms); this.stock=Objects.requireNonNull(stock);
        this.warehouses=Objects.requireNonNull(warehouses); this.purchases=Objects.requireNonNull(purchases);
    }

    public List<MaterialRequirement> calculate(Session session,long orderId,Map<Long,Long> lineBomVersions,long warehouseId) {
        Map<Long,Long> selected=validateInputs(orderId,lineBomVersions,warehouseId);
        return transactions.inTransaction(c -> {
            authorization.require(c,session,Permission.READ_OPERATIONS);
            return computeRequirements(c,orderId,selected,warehouseId);
        });
    }

    /**
     * Returns active unreceived purchase quantities (quantity - received_qty) per materialId
     * across all non-cancelled MRP purchase orders linked to the given customer order.
     */
    public Map<Long,Long> openPurchaseQuantities(Session session,long orderId) {
        id(orderId);
        return transactions.inTransaction(c -> {
            authorization.require(c,session,Permission.READ_OPERATIONS);
            orders.find(c,orderId).orElseThrow(() -> missing("Order"));
            return purchases.openMrpOrderedQuantities(c,orderId);
        });
    }

    /**
     * Creates a DRAFT PurchaseOrder directly from the remaining net material shortages
     * (shortageQty minus already open unreceived MRP purchase order quantities) for the customer order.
     */
    public PurchaseOrder createPurchaseOrder(Session session,long orderId,Map<Long,Long> lineBomVersions,long warehouseId,
                                             String purchaseOrderNumber,long supplierId) {
        return createPurchaseOrder(session,orderId,lineBomVersions,warehouseId,purchaseOrderNumber,supplierId,null);
    }

    /**
     * Creates a DRAFT PurchaseOrder from MRP shortages and establishes a persistent traceability link
     * between the customer order, target warehouse, and generated purchase order.
     * If requestedQuantities is null, all remaining positive net shortages are included automatically.
     */
    public PurchaseOrder createPurchaseOrder(Session session,long orderId,Map<Long,Long> lineBomVersions,long warehouseId,
                                             String purchaseOrderNumber,long supplierId,Map<Long,Long> requestedQuantities) {
        Map<Long,Long> selected=validateInputs(orderId,lineBomVersions,warehouseId);
        String number=code(purchaseOrderNumber);
        id(supplierId);
        return transactions.inTransaction(c -> {
            long actor=authorization.require(c,session,Permission.MANAGE_PURCHASING);
            authorization.require(c,session,Permission.READ_OPERATIONS);
            if(!purchases.supplierExists(c,supplierId)) throw missing("Supplier");
            var order=orders.find(c,orderId).orElseThrow(() -> missing("Order"));
            List<MaterialRequirement> requirements=computeRequirements(c,orderId,selected,warehouseId);
            Map<Long,MaterialRequirement> reqByMaterial=new HashMap<>();
            for(var req:requirements) reqByMaterial.put(req.materialId(),req);

            Map<Long,Long> toOrder=new TreeMap<>();
            if(requestedQuantities==null) {
                Map<Long,Long> openOrdered=purchases.openMrpOrderedQuantities(c,orderId);
                for(var req:requirements) {
                    long open=openOrdered.getOrDefault(req.materialId(),0L);
                    long netShortage=req.shortageQty()>open?Math.subtractExact(req.shortageQty(),open):0L;
                    if(netShortage>0) {
                        var unit=purchases.materialUnit(c,req.materialId()).orElseThrow(() -> missing("Material"));
                        if(unit==MaterialUnit.PIECE && netShortage%1000!=0) {
                            netShortage=Math.multiplyExact((netShortage+999L)/1000L,1000L);
                        }
                        PurchaseValidation.quantity(netShortage);
                        toOrder.put(req.materialId(),netShortage);
                    }
                }
            } else {
                for(var entry:requestedQuantities.entrySet()) {
                    if(entry.getKey()==null || entry.getValue()==null) invalid("Material quantity selection cannot contain null entries");
                    long materialId=entry.getKey();
                    long quantity=entry.getValue();
                    id(materialId);
                    if(quantity==0L) continue;
                    PurchaseValidation.quantity(quantity);
                    var req=reqByMaterial.get(materialId);
                    if(req==null) invalid("Material is not part of the selected BOM requirements for this order");
                    if(req.shortageQty()<=0) throw new RegulonException(ErrorCode.BUSINESS_RULE,"Material has no shortage for the selected warehouse");
                    var unit=purchases.materialUnit(c,materialId).orElseThrow(() -> missing("Material"));
                    if(unit==MaterialUnit.PIECE && quantity%1000!=0) invalid("Piece quantities must be whole units (multiples of 1000)");
                    toOrder.put(materialId,quantity);
                }
            }

            if(toOrder.isEmpty()) {
                throw new RegulonException(ErrorCode.BUSINESS_RULE,"No material shortages remain to purchase for this order");
            }

            long poId=purchases.insertOrder(c,number,supplierId,actor);
            for(var entry:toOrder.entrySet()) {
                purchases.insertLine(c,poId,entry.getKey(),entry.getValue());
            }
            purchases.insertMrpLink(c,poId,orderId,warehouseId,actor);
            record(c,actor,"Purchasing","CREATED_FROM_MRP",number,
                    "Customer order #"+orderId+" ("+order.orderNumber()+"); warehouse #"+warehouseId+"; lines "+toOrder.size());
            purchases.recordOrderAudit(c,orderId,"MRP_PO_CREATED",
                    number+" (#"+poId+") created from MRP shortages ("+toOrder.size()+" material line(s))",actor);
            return purchases.find(c,poId).orElseThrow(() -> missing("Purchase order"));
        });
    }

    private static Map<Long,Long> validateInputs(long orderId,Map<Long,Long> lineBomVersions,long warehouseId) {
        id(orderId); id(warehouseId);
        if(lineBomVersions==null || lineBomVersions.entrySet().stream().anyMatch(e -> e.getKey()==null || e.getValue()==null)) {
            invalid("A BOM selection is required for every order line");
        }
        Map<Long,Long> selected=Map.copyOf(lineBomVersions);
        selected.forEach((line,bom) -> {id(line); id(bom);});
        return selected;
    }

    private List<MaterialRequirement> computeRequirements(Connection c,long orderId,Map<Long,Long> selected,long warehouseId) throws SQLException {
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
    }
}
