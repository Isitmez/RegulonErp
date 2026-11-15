package com.regulon.materials.application;

import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.inventory.persistence.WarehouseRepository;
import com.regulon.materials.domain.MaterialRequirement;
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

public final class MaterialRequirementsService {
    private final TransactionManager transactions;
    private final Authorization authorization;
    private final OrderRepository orders;
    private final BomRepository boms;
    private final RequirementsRepository stock;
    private final WarehouseRepository warehouses;

    public MaterialRequirementsService(TransactionManager transactions,Authorization authorization,OrderRepository orders,
                                       BomRepository boms,RequirementsRepository stock,WarehouseRepository warehouses) {
        this.transactions=Objects.requireNonNull(transactions); this.authorization=Objects.requireNonNull(authorization);
        this.orders=Objects.requireNonNull(orders); this.boms=Objects.requireNonNull(boms); this.stock=Objects.requireNonNull(stock);
        this.warehouses=Objects.requireNonNull(warehouses);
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
