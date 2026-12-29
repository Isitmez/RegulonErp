package com.regulon.shipment.application;

import com.regulon.activity.persistence.ActivityRepository;
import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.orders.domain.CustomerOrder;
import com.regulon.orders.domain.OrderStatus;
import com.regulon.orders.persistence.OrderRepository;
import com.regulon.security.application.Authorization;
import com.regulon.security.domain.Permission;
import com.regulon.security.domain.Session;
import com.regulon.shipment.domain.*;
import com.regulon.shipment.persistence.ShipmentRepository;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import static com.regulon.masterdata.domain.MasterDataValidation.*;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

/** Posts shipments, approved stock consumption and order fulfillment in one transaction. */
public final class ShipmentService implements ShipmentServiceApi {
    private final TransactionManager transactions;
    private final Authorization authorization;
    private final ShipmentRepository shipments;
    private final OrderRepository orders;

    public ShipmentService(TransactionManager transactions,Authorization authorization,ShipmentRepository shipments,OrderRepository orders) {
        this.transactions=Objects.requireNonNull(transactions); this.authorization=Objects.requireNonNull(authorization);
        this.shipments=Objects.requireNonNull(shipments); this.orders=Objects.requireNonNull(orders);
    }

    public Shipment create(Session session,String shipmentNumber,long orderId) {
        String number=code(shipmentNumber); id(orderId);
        return transactions.inTransaction(connection -> {
            long actor=authorization.require(connection,session,Permission.MANAGE_SHIPMENTS);
            openOrder(order(connection,orderId));
            return shipment(connection,shipments.insert(connection,number,orderId,actor));
        });
    }

    public ShipmentItem addItem(Session session,long shipmentId,long stockId,long quantity) {
        id(shipmentId); id(stockId); quantity(quantity);
        return transactions.inTransaction(connection -> {
            long actor=authorization.require(connection,session,Permission.MANAGE_SHIPMENTS);
            Shipment shipment=shipment(connection,shipmentId); draft(shipment);
            openOrder(order(connection,shipment.orderId()));
            FinishedStock stock=stock(connection,stockId); belongsToOrder(stock,shipment.orderId());
            if(quantity>stock.availableQuantity()) rule("Shipment item exceeds available quality-approved stock");
            long itemId=shipments.insertItem(connection,shipmentId,stockId,quantity);
            ActivityRepository.record(connection,actor,"Shipments","ITEM_ADDED",shipment.shipmentNumber(),"Item #"+itemId+"; approved stock #"+stockId+"; quantity "+quantity);
            return item(shipment(connection,shipmentId),itemId);
        });
    }

    public ShipmentItem updateItem(Session session,long shipmentId,long itemId,long quantity) {
        id(shipmentId); id(itemId); quantity(quantity);
        return transactions.inTransaction(connection -> {
            long actor=authorization.require(connection,session,Permission.MANAGE_SHIPMENTS);
            Shipment shipment=shipment(connection,shipmentId); draft(shipment);
            openOrder(order(connection,shipment.orderId()));
            var old=item(shipment,itemId); var stock=stock(connection,old.finishedStockId());
            belongsToOrder(stock,shipment.orderId());
            if(quantity>stock.availableQuantity()) rule("Shipment item exceeds available quality-approved stock");
            shipments.updateItem(connection,itemId,quantity);
            ActivityRepository.record(connection,actor,"Shipments","ITEM_UPDATED",shipment.shipmentNumber(),"Item #"+itemId+"; quantity "+old.quantity()+" -> "+quantity); return item(shipment(connection,shipmentId),itemId);
        });
    }

    public Shipment removeItem(Session session,long shipmentId,long itemId) {
        id(shipmentId); id(itemId);
        return transactions.inTransaction(connection -> {
            long actor=authorization.require(connection,session,Permission.MANAGE_SHIPMENTS);
            Shipment shipment=shipment(connection,shipmentId); draft(shipment); item(shipment,itemId);
            shipments.removeItem(connection,itemId);
            ActivityRepository.record(connection,actor,"Shipments","ITEM_REMOVED",shipment.shipmentNumber(),"Item #"+itemId); return shipment(connection,shipmentId);
        });
    }

    public Shipment post(Session session,String operationKey,long shipmentId) {
        id(shipmentId); String key=required(operationKey,"Shipment operation key",128);
        return transactions.inTransaction(connection -> {
            long actor=authorization.require(connection,session,Permission.MANAGE_SHIPMENTS);
            Shipment shipment=shipment(connection,shipmentId);
            if(shipments.operationExists(connection,key) || shipment.status()==ShipmentStatus.POSTED) {
                throw new RegulonException(ErrorCode.DUPLICATE_OPERATION,"Shipment has already been posted");
            }
            draft(shipment); CustomerOrder order=order(connection,shipment.orderId()); openOrder(order);
            if(shipment.items().isEmpty()) rule("An empty shipment cannot be posted");
            Map<Long,Long> requestedByLine=new HashMap<>();
            for(var item:shipment.items()) {
                var stock=stock(connection,item.finishedStockId()); belongsToOrder(stock,order.id());
                if(item.quantity()>stock.availableQuantity()) rule("Insufficient available quality-approved finished stock");
                requestedByLine.merge(stock.orderLineId(),item.quantity(),Math::addExact);
            }
            var lines=orders.lines(connection,order.id());
            for(var line:lines) {
                long previouslyShipped=shipments.shippedForOrderLine(connection,line.id());
                long requested=requestedByLine.getOrDefault(line.id(),0L);
                if(previouslyShipped>line.quantity() || requested>line.quantity()-previouslyShipped) {
                    rule("Shipment quantity exceeds the remaining customer order line");
                }
            }
            for(var item:shipment.items()) {
                shipments.shipStock(connection,item.finishedStockId(),item.quantity());
                shipments.movement(connection,shipment.id(),item.finishedStockId(),item.quantity(),actor);
            }
            shipments.post(connection,shipmentId,key);
            boolean fulfilled=!lines.isEmpty();
            for(var line:lines) {
                if(shipments.shippedForOrderLine(connection,line.id())!=line.quantity()) fulfilled=false;
            }
            OrderStatus next=fulfilled?OrderStatus.FULFILLED:OrderStatus.PARTIALLY_FULFILLED;
            if(order.status()!=next) {
                orders.status(connection,order.id(),next);
                orders.history(connection,order.id(),order.status(),next,actor);
            }
            return shipment(connection,shipmentId);
        });
    }

    // ------------------------------------------------------------------ one-step preparation, packing and overview

    /** Approved stock of an order that can still be shipped, with what draft shipments already hold. */
    public List<ShippableStock> shippable(Session session,long orderId) {
        id(orderId);
        return transactions.inTransaction(c -> { authorization.require(c,session,Permission.READ_OPERATIONS); order(c,orderId); return shipments.shippable(c,orderId); });
    }

    /**
     * Creates a draft shipment with all its items and packing in one transaction. Items are approved stock id → pieces;
     * pieces may not exceed the free approved stock (not on other drafts) nor what the order lines still need.
     */
    public Shipment prepare(Session session,String shipmentNumber,long orderId,Map<Long,Long> items,Packing packing) {
        String number=code(shipmentNumber); id(orderId); Objects.requireNonNull(packing,"packing");
        if(items==null||items.isEmpty()||items.size()>500) invalid("Choose 1 to 500 stock lines");
        var wanted=new java.util.LinkedHashMap<Long,Long>();
        for(var entry:items.entrySet()) { if(entry.getKey()==null||entry.getValue()==null) invalid("Every line needs stock and pieces"); id(entry.getKey());
            if(entry.getValue()!=0) { quantity(entry.getValue()); wanted.put(entry.getKey(),entry.getValue()); } }
        if(wanted.isEmpty()) invalid("Enter pieces for at least one line");
        return transactions.inTransaction(connection -> {
            long actor=authorization.require(connection,session,Permission.MANAGE_SHIPMENTS);
            openOrder(order(connection,orderId));
            var stock=new HashMap<Long,ShippableStock>(); for(var s:shipments.shippable(connection,orderId)) stock.put(s.finishedStockId(),s);
            var byLine=new HashMap<Long,Long>(); var lineRemaining=new HashMap<Long,Long>(); var lineDrafts=new HashMap<Long,Long>();
            for(var s:stock.values()) { lineRemaining.put(s.orderLineId(),s.lineRemaining()); lineDrafts.merge(s.orderLineId(),s.inDrafts(),Math::addExact); }
            for(var entry:wanted.entrySet()) {
                var s=stock.get(entry.getKey());
                if(s==null) rule("Stock line does not belong to this order or has nothing left to ship");
                if(entry.getValue()>s.available()-s.inDrafts()) rule("Pieces exceed the free approved stock of "+s.sku());
                byLine.merge(s.orderLineId(),entry.getValue(),Math::addExact);
            }
            for(var entry:byLine.entrySet())
                if(entry.getValue()>lineRemaining.get(entry.getKey())-lineDrafts.getOrDefault(entry.getKey(),0L)) rule("Pieces exceed what the order line still needs");
            long shipmentId=shipments.insert(connection,number,orderId,actor);
            for(var entry:wanted.entrySet()) shipments.insertItem(connection,shipmentId,entry.getKey(),entry.getValue());
            shipments.savePacking(connection,shipmentId,packing);
            ActivityRepository.record(connection,actor,"Shipments","PREPARED",number,wanted.size()+" line(s); "+wanted.values().stream().mapToLong(Long::longValue).sum()+" pieces");
            return shipment(connection,shipmentId);
        });
    }

    /** Sets cartons, weights, carrier and tracking number; allowed until the shipment is cancelled. */
    public Packing savePacking(Session session,long shipmentId,Packing packing) {
        id(shipmentId); Objects.requireNonNull(packing,"packing");
        return transactions.inTransaction(c -> {
            long actor=authorization.require(c,session,Permission.MANAGE_SHIPMENTS);
            var shipment=shipment(c,shipmentId);
            if(shipment.status()==ShipmentStatus.CANCELLED) rule("Cancelled shipment cannot be changed");
            shipments.savePacking(c,shipmentId,packing);
            ActivityRepository.record(c,actor,"Shipments","PACKING_SAVED",shipment.shipmentNumber(),packing.piecesPerCarton()+" pcs/carton"+(packing.tracking()==null?"":"; "+packing.tracking()));
            return shipments.packing(c,shipmentId).orElseThrow();
        });
    }

    public Optional<Packing> packing(Session session,long shipmentId) {
        id(shipmentId);
        return transactions.inTransaction(c -> { authorization.require(c,session,Permission.READ_OPERATIONS); shipment(c,shipmentId); return shipments.packing(c,shipmentId); });
    }

    /** Shipment items with style, colour and size, in packing order. */
    public List<ShipmentLine> lines(Session session,long shipmentId) {
        id(shipmentId);
        return transactions.inTransaction(c -> { authorization.require(c,session,Permission.READ_OPERATIONS); shipment(c,shipmentId); return shipments.lines(c,shipmentId); });
    }

    /** Orders with unassigned approved stock and the latest shipments with delivery and packing. */
    public ShippingOverview overview(Session session) {
        return transactions.inTransaction(c -> {
            authorization.require(c,session,Permission.READ_OPERATIONS);
            var rows=new java.util.ArrayList<ShippingOverview.ShipmentRow>();
            for(var head:shipments.boardHeads(c,300)) {
                var shipment=shipment(c,head.id()); var packing=shipments.packing(c,head.id()).orElse(null);
                long pieces=shipment.items().stream().mapToLong(ShipmentItem::quantity).sum();
                long cartons=packing==null?0:shipments.lines(c,head.id()).stream().mapToLong(l -> packing.cartons(l.quantity())).sum();
                String stage=switch(shipment.status()){case DRAFT->"DRAFT";case CANCELLED->"CANCELLED";case POSTED->head.deliveredAt()==null?"IN_TRANSIT":"DELIVERED";};
                rows.add(new ShippingOverview.ShipmentRow(shipment,head.orderNumber(),head.customer(),pieces,stage,head.receiver(),head.address(),
                        head.plannedDispatch()==null?null:java.time.LocalDate.parse(head.plannedDispatch()),head.deliveredAt(),packing,cartons));
            }
            return new ShippingOverview(shipments.readyOrders(c),rows);
        });
    }

    public Shipment cancel(Session session,long shipmentId) {
        id(shipmentId);
        return transactions.inTransaction(connection -> {
            long actor=authorization.require(connection,session,Permission.MANAGE_SHIPMENTS);
            Shipment shipment=shipment(connection,shipmentId); draft(shipment);
            shipments.cancel(connection,shipmentId);
            ActivityRepository.record(connection,actor,"Shipments","CANCELLED",shipment.shipmentNumber(),"Shipment #"+shipmentId); return shipment(connection,shipmentId);
        });
    }

    public Shipment get(Session session,long shipmentId) {
        id(shipmentId); return transactions.inTransaction(connection -> {
            authorization.require(connection,session,Permission.READ_OPERATIONS); return shipment(connection,shipmentId);
        });
    }

    public List<Shipment> list(Session session) { return list(session,null,100,0); }
    public List<Shipment> list(Session session,Long orderId,int limit,int offset) {
        if(orderId!=null) id(orderId); page(limit,offset);
        return transactions.inTransaction(connection -> {
            authorization.require(connection,session,Permission.READ_OPERATIONS);
            if(orderId!=null) order(connection,orderId);
            return shipments.list(connection,orderId,limit,offset);
        });
    }

    public FinishedStock finishedStock(Session session,long stockId) {
        id(stockId); return transactions.inTransaction(connection -> {
            authorization.require(connection,session,Permission.READ_OPERATIONS); return stock(connection,stockId);
        });
    }

    public List<FinishedStock> availableStock(Session session,long orderId) { return availableStock(session,orderId,100,0); }
    public List<FinishedStock> availableStock(Session session,long orderId,int limit,int offset) {
        id(orderId); page(limit,offset); return transactions.inTransaction(connection -> {
            authorization.require(connection,session,Permission.READ_OPERATIONS); order(connection,orderId);
            return shipments.availableStock(connection,orderId,limit,offset);
        });
    }

    private Shipment shipment(Connection connection,long id) throws SQLException { return shipments.find(connection,id).orElseThrow(()->missing("Shipment")); }
    private CustomerOrder order(Connection connection,long id) throws SQLException { return orders.find(connection,id).orElseThrow(()->missing("Order")); }
    private FinishedStock stock(Connection connection,long id) throws SQLException { return shipments.stock(connection,id).orElseThrow(()->missing("Approved finished stock")); }
    private static ShipmentItem item(Shipment shipment,long id) { return shipment.items().stream().filter(item->item.id()==id).findFirst().orElseThrow(()->missing("Item in this shipment")); }
    private static void draft(Shipment shipment) { if(shipment.status()!=ShipmentStatus.DRAFT) rule("Only draft shipments can be changed"); }
    private static void openOrder(CustomerOrder order) { if(order.status()!=OrderStatus.IN_PRODUCTION && order.status()!=OrderStatus.PARTIALLY_FULFILLED) rule("Order is not open for shipment"); }
    private static void belongsToOrder(FinishedStock stock,long orderId) { if(stock.orderId()!=orderId) rule("Finished stock belongs to a different customer order"); }
    private static void quantity(long quantity) { if(quantity<1 || quantity>1_000_000_000L) invalid("Shipment quantity must be 1 to 1000000000 whole pieces"); }
    private static void rule(String message) { throw new RegulonException(ErrorCode.BUSINESS_RULE,message); }
}
