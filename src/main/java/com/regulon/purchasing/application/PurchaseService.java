package com.regulon.purchasing.application;

import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.inventory.application.StockPosting;
import com.regulon.inventory.domain.MaterialUnit;
import com.regulon.purchasing.domain.*;
import com.regulon.purchasing.persistence.PurchaseRepository;
import com.regulon.security.application.Authorization;
import com.regulon.security.domain.Permission;
import com.regulon.security.domain.Session;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashSet;
import static com.regulon.activity.persistence.ActivityRepository.record;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import static com.regulon.masterdata.domain.MasterDataValidation.*;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

/** Owns atomic purchase and inventory workflows; no repository commits independently. */
public final class PurchaseService {
    private final TransactionManager transactions;
    private final Authorization authorization;
    private final PurchaseRepository purchases;
    private final StockPosting stock;

    public PurchaseService(TransactionManager transactions,Authorization authorization,PurchaseRepository purchases,StockPosting stock) {
        this.transactions=Objects.requireNonNull(transactions);this.authorization=Objects.requireNonNull(authorization);
        this.purchases=Objects.requireNonNull(purchases);this.stock=Objects.requireNonNull(stock);
    }

    public PurchaseOrder create(Session session,String orderNumber,long supplierId) {
        String number=code(orderNumber);id(supplierId);
        return transactions.inTransaction(c->{
            long actor=authorization.require(c,session,Permission.MANAGE_PURCHASING);
            if(!purchases.supplierExists(c,supplierId))throw missing("Supplier");
            return order(c,purchases.insertOrder(c,number,supplierId,actor));
        });
    }

    public PurchaseOrderLine addLine(Session session,long orderId,long materialId,long quantity) {
        id(orderId);id(materialId);PurchaseValidation.quantity(quantity);
        return transactions.inTransaction(c->{
            long actor=authorization.require(c,session,Permission.MANAGE_PURCHASING);draft(order(c,orderId));
            materialQuantity(c,materialId,quantity);
            long line=purchases.insertLine(c,orderId,materialId,quantity);record(c,actor,"Purchasing","LINE_ADDED","Purchase #"+orderId,"Line #"+line+"; quantity (thousandths) "+quantity);return line(order(c,orderId),line);
        });
    }

    public PurchaseOrderLine updateLine(Session session,long orderId,long lineId,long quantity) {
        id(orderId);id(lineId);PurchaseValidation.quantity(quantity);
        return transactions.inTransaction(c->{
            long actor=authorization.require(c,session,Permission.MANAGE_PURCHASING);PurchaseOrder order=order(c,orderId);draft(order);
            PurchaseOrderLine line=line(order,lineId);materialQuantity(c,line.materialId(),quantity);
            purchases.updateLine(c,lineId,quantity);record(c,actor,"Purchasing","LINE_UPDATED",order.orderNumber(),"Line #"+lineId+"; quantity (thousandths) "+line.quantity()+" -> "+quantity);return line(order(c,orderId),lineId);
        });
    }

    public void removeLine(Session session,long orderId,long lineId) {
        id(orderId);id(lineId);
        transactions.inTransaction(c->{
            long actor=authorization.require(c,session,Permission.MANAGE_PURCHASING);PurchaseOrder order=order(c,orderId);draft(order);line(order,lineId);
            purchases.removeLine(c,lineId);record(c,actor,"Purchasing","LINE_REMOVED",order.orderNumber(),"Line #"+lineId);return null;
        });
    }

    public PurchaseOrder placeOrder(Session session,long orderId) {
        id(orderId);
        return transactions.inTransaction(c->{
            long actor=authorization.require(c,session,Permission.MANAGE_PURCHASING);PurchaseOrder order=order(c,orderId);draft(order);
            if(order.lines().isEmpty())rule("An empty purchase order cannot be placed");
            purchases.status(c,orderId,PurchaseStatus.ORDERED);record(c,actor,"Purchasing","ORDERED",order.orderNumber(),"Purchase #"+orderId);
            var mrpLink=purchases.findMrpLink(c,orderId);
            if(mrpLink.isPresent()) purchases.recordOrderAudit(c,mrpLink.get().customerOrderId(),"MRP_PO_ORDERED",order.orderNumber()+" (#"+orderId+")",actor);
            return order(c,orderId);
        });
    }

    public PurchaseOrder cancel(Session session,long orderId) {
        id(orderId);
        return transactions.inTransaction(c->{
            long actor=authorization.require(c,session,Permission.MANAGE_PURCHASING);PurchaseOrder order=order(c,orderId);
            if(order.status()!=PurchaseStatus.DRAFT&&order.status()!=PurchaseStatus.ORDERED)rule("Only an unreceived purchase order can be cancelled");
            if(order.lines().stream().anyMatch(l->l.receivedQuantity()!=0))rule("Received purchase order cannot be cancelled");
            purchases.status(c,orderId,PurchaseStatus.CANCELLED);record(c,actor,"Purchasing","CANCELLED",order.orderNumber(),"Purchase #"+orderId);
            var mrpLink=purchases.findMrpLink(c,orderId);
            if(mrpLink.isPresent()) purchases.recordOrderAudit(c,mrpLink.get().customerOrderId(),"MRP_PO_CANCELLED",order.orderNumber()+" (#"+orderId+")",actor);
            return order(c,orderId);
        });
    }

    public GoodsReceipt receive(Session session,long orderId,String receiptKey,long warehouseId,List<ReceiptLineInput> inputs) {
        id(orderId);id(warehouseId);String key=required(receiptKey,"Receipt key",128);
        if(inputs==null||inputs.isEmpty()||inputs.size()>500||inputs.stream().anyMatch(Objects::isNull))invalid("Receipt must contain 1 to 500 valid lines");
        List<ReceiptLineInput> lines=List.copyOf(inputs);var ids=new HashSet<Long>();
        for(var input:lines)if(!ids.add(input.lineId()))invalid("A purchase line can occur once per receipt");
        return transactions.inTransaction(c->{
            long actor=authorization.require(c,session,Permission.MANAGE_PURCHASING);
            if(purchases.receiptKeyExists(c,key))throw new RegulonException(ErrorCode.DUPLICATE_OPERATION,"Receipt key has already been posted");
            PurchaseOrder order=order(c,orderId);
            if(order.status()!=PurchaseStatus.ORDERED&&order.status()!=PurchaseStatus.PARTIALLY_RECEIVED)rule("Purchase order is not open for receiving");
            if(!purchases.warehouseExists(c,warehouseId))throw missing("Warehouse");
            // Validate every line before creating any receipt or stock movement.
            for(var input:lines){
                var line=line(order,input.lineId());materialQuantity(c,line.materialId(),input.quantity());
                if(input.quantity()>line.quantity()-line.receivedQuantity())rule("Receipt exceeds the remaining purchase quantity");
            }
            long receipt=purchases.insertReceipt(c,key,orderId,warehouseId,actor);
            for(var input:lines){
                var line=line(order,input.lineId());
                long lot=stock.receipt(c,actor,"PO_RECEIPT:"+receipt+":"+line.id(),line.materialId(),warehouseId,input.lotCode(),input.rollCode(),input.quantity());
                purchases.receiptLine(c,receipt,line.id(),lot,input.quantity());purchases.addReceived(c,line.id(),input.quantity());
            }
            boolean complete=purchases.lines(c,orderId).stream().allMatch(l->l.receivedQuantity()==l.quantity());
            purchases.status(c,orderId,complete?PurchaseStatus.RECEIVED:PurchaseStatus.PARTIALLY_RECEIVED);
            var mrpLink=purchases.findMrpLink(c,orderId);
            if(mrpLink.isPresent()) purchases.recordOrderAudit(c,mrpLink.get().customerOrderId(),complete?"MRP_PO_RECEIVED":"MRP_PO_PARTIALLY_RECEIVED",order.orderNumber()+" (#"+orderId+") receipt #"+receipt,actor);
            return purchases.findReceipt(c,receipt).orElseThrow(()->missing("Goods receipt"));
        });
    }

    public PurchaseOrder get(Session session,long orderId) {
        id(orderId);return transactions.inTransaction(c->{authorization.require(c,session,Permission.READ_OPERATIONS);return order(c,orderId);});
    }

    public List<PurchaseOrder> list(Session session){return list(session,100,0);}
    public List<PurchaseOrder> list(Session session,int limit,int offset){
        page(limit,offset);return transactions.inTransaction(c->{authorization.require(c,session,Permission.READ_OPERATIONS);return purchases.list(c,limit,offset);});
    }

    public GoodsReceipt getReceipt(Session session,long receiptId){
        id(receiptId);return transactions.inTransaction(c->{authorization.require(c,session,Permission.READ_OPERATIONS);return purchases.findReceipt(c,receiptId).orElseThrow(()->missing("Goods receipt"));});
    }

    public Optional<MrpPurchaseLink> getMrpLink(Session session,long orderId){
        id(orderId);return transactions.inTransaction(c->{authorization.require(c,session,Permission.READ_OPERATIONS);order(c,orderId);return purchases.findMrpLink(c,orderId);});
    }

    public Map<Long,MrpPurchaseLink> listMrpLinks(Session session){
        return transactions.inTransaction(c->{authorization.require(c,session,Permission.READ_OPERATIONS);return purchases.listMrpLinks(c);});
    }

    public List<PurchaseOrder> listByCustomerOrder(Session session,long customerOrderId){
        id(customerOrderId);return transactions.inTransaction(c->{authorization.require(c,session,Permission.READ_OPERATIONS);return purchases.listByCustomerOrder(c,customerOrderId);});
    }

    private PurchaseOrder order(Connection c,long id)throws SQLException{return purchases.find(c,id).orElseThrow(()->missing("Purchase order"));}
    private static PurchaseOrderLine line(PurchaseOrder order,long lineId){return order.lines().stream().filter(l->l.id()==lineId).findFirst().orElseThrow(()->missing("Purchase line in this order"));}
    private static void draft(PurchaseOrder order){if(order.status()!=PurchaseStatus.DRAFT)rule("Only draft purchase orders can be edited");}
    private void materialQuantity(Connection c,long material,long quantity)throws SQLException{
        var unit=purchases.materialUnit(c,material).orElseThrow(()->missing("Material"));
        if(unit==MaterialUnit.PIECE&&quantity%1000!=0)invalid("Piece quantities must be whole units (multiples of 1000)");
    }
    private static void rule(String message){throw new RegulonException(ErrorCode.BUSINESS_RULE,message);}
}
