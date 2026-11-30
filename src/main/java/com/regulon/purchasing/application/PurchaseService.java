package com.regulon.purchasing.application;

import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.inventory.application.StockPosting;
import com.regulon.inventory.domain.MaterialUnit;
import com.regulon.purchasing.domain.*;
import com.regulon.purchasing.persistence.PurchaseRepository;
import com.regulon.pricing.application.PricingEngine;
import com.regulon.pricing.domain.Currency;
import com.regulon.pricing.domain.Money;
import com.regulon.pricing.domain.PurchaseValuation;
import com.regulon.pricing.persistence.PricingRepository;
import com.regulon.security.application.Authorization;
import com.regulon.security.domain.Permission;
import com.regulon.security.domain.Session;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashSet;
import static com.regulon.activity.persistence.ActivityRepository.record;
import java.util.List;
import java.util.Objects;
import static com.regulon.masterdata.domain.MasterDataValidation.*;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

/** Owns atomic purchase and inventory workflows; no repository commits independently. */
public final class PurchaseService {
    private final TransactionManager transactions;
    private final Authorization authorization;
    private final PurchaseRepository purchases;
    private final StockPosting stock;
    private final PricingRepository prices;
    private final PricingEngine pricing;

    public PurchaseService(TransactionManager transactions,Authorization authorization,PurchaseRepository purchases,StockPosting stock,
                           PricingRepository prices,PricingEngine pricing) {
        this.transactions=Objects.requireNonNull(transactions);this.authorization=Objects.requireNonNull(authorization);
        this.purchases=Objects.requireNonNull(purchases);this.stock=Objects.requireNonNull(stock);
        this.prices=Objects.requireNonNull(prices);this.pricing=Objects.requireNonNull(pricing);
    }

    /** Creates a draft purchase order priced in {@code currency}; the exchange rate is locked when it is placed. */
    public PurchaseOrder create(Session session,String orderNumber,long supplierId,String currency) {
        String number=code(orderNumber);id(supplierId);String code=Currency.code(currency);
        return transactions.inTransaction(c->{
            long actor=authorization.require(c,session,Permission.MANAGE_PURCHASING);
            if(!purchases.supplierExists(c,supplierId))throw missing("Supplier");
            if(!prices.currencyExists(c,code))throw missing("Currency");
            var order=order(c,purchases.insertOrder(c,number,supplierId,actor));
            prices.savePurchaseTerms(c,order.id(),code,null);
            record(c,actor,"Purchasing","CREATED",number,"Currency "+code);
            return order;
        });
    }

    public PurchaseValuation setCurrency(Session session,long orderId,String currency) {
        id(orderId);String code=Currency.code(currency);
        return transactions.inTransaction(c->{
            long actor=authorization.require(c,session,Permission.MANAGE_PURCHASING);var order=order(c,orderId);draft(order);
            if(!prices.currencyExists(c,code))throw missing("Currency");
            prices.savePurchaseTerms(c,orderId,code,null);record(c,actor,"Purchasing","CURRENCY_SET",order.orderNumber(),code);
            return valuation(c,order);
        });
    }

    /** Sets the unit price of a draft line, per base unit (metre, kilogram or piece) in the order currency. */
    public PurchaseValuation setLinePrice(Session session,long orderId,long lineId,long unitPriceMinor) {
        id(orderId);id(lineId);Money.amount(unitPriceMinor,"Unit price");
        return transactions.inTransaction(c->{
            long actor=authorization.require(c,session,Permission.MANAGE_PURCHASING);var order=order(c,orderId);draft(order);line(order,lineId);
            prices.savePurchasePrice(c,lineId,unitPriceMinor);
            record(c,actor,"Purchasing","LINE_PRICED",order.orderNumber(),"Line #"+lineId+"; unit price (minor) "+unitPriceMinor);
            return valuation(c,order);
        });
    }

    /** Adds a priced line in one step. */
    public PurchaseOrderLine addLine(Session session,long orderId,long materialId,long quantity,long unitPriceMinor) {
        id(orderId);id(materialId);PurchaseValidation.quantity(quantity);Money.amount(unitPriceMinor,"Unit price");
        return transactions.inTransaction(c->{
            long actor=authorization.require(c,session,Permission.MANAGE_PURCHASING);var order=order(c,orderId);draft(order);
            materialQuantity(c,materialId,quantity);
            long line=purchases.insertLine(c,orderId,materialId,quantity);prices.savePurchasePrice(c,line,unitPriceMinor);
            record(c,actor,"Purchasing","LINE_ADDED","Purchase #"+orderId,"Line #"+line+"; quantity (thousandths) "+quantity+"; unit price (minor) "+unitPriceMinor);
            return line(order(c,orderId),line);
        });
    }

    public PurchaseValuation valuation(Session session,long orderId) {
        id(orderId);
        return transactions.inTransaction(c->{authorization.require(c,session,Permission.READ_OPERATIONS);return valuation(c,order(c,orderId));});
    }

    private PurchaseValuation valuation(Connection c,PurchaseOrder order)throws SQLException{
        var terms=prices.purchaseTerms(c,order.id()).orElse(new PricingRepository.PurchaseTerms(Money.BASE,null));
        var unitPrices=prices.purchasePrices(c,order.id());
        boolean locked=terms.rateMicros()!=null;
        Long rate=locked?terms.rateMicros():pricing.rate(c,terms.currency(),pricing.today()).orElse(null);
        long total=0;
        for(var line:order.lines()){Long price=unitPrices.get(line.id());if(price!=null)total=Money.add(total,Money.lineTotal(line.quantity(),price));}
        boolean fully=!order.lines().isEmpty()&&order.lines().stream().allMatch(l->unitPrices.containsKey(l.id()));
        return new PurchaseValuation(order.id(),terms.currency(),rate,locked,unitPrices,total,rate==null?null:Money.toBase(total,rate),fully);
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
            prices.forgetPurchaseLine(c,lineId);purchases.removeLine(c,lineId);record(c,actor,"Purchasing","LINE_REMOVED",order.orderNumber(),"Line #"+lineId);return null;
        });
    }

    public PurchaseOrder placeOrder(Session session,long orderId) {
        id(orderId);
        return transactions.inTransaction(c->{
            long actor=authorization.require(c,session,Permission.MANAGE_PURCHASING);PurchaseOrder order=order(c,orderId);draft(order);
            if(order.lines().isEmpty())rule("An empty purchase order cannot be placed");
            String currency=prices.purchaseTerms(c,orderId).map(PricingRepository.PurchaseTerms::currency).orElse(Money.BASE);
            prices.savePurchaseTerms(c,orderId,currency,pricing.requireRate(c,currency,pricing.today()));
            purchases.status(c,orderId,PurchaseStatus.ORDERED);record(c,actor,"Purchasing","ORDERED",order.orderNumber(),"Purchase #"+orderId);return order(c,orderId);
        });
    }

    public PurchaseOrder cancel(Session session,long orderId) {
        id(orderId);
        return transactions.inTransaction(c->{
            long actor=authorization.require(c,session,Permission.MANAGE_PURCHASING);PurchaseOrder order=order(c,orderId);
            if(order.status()!=PurchaseStatus.DRAFT&&order.status()!=PurchaseStatus.ORDERED)rule("Only an unreceived purchase order can be cancelled");
            if(order.lines().stream().anyMatch(l->l.receivedQuantity()!=0))rule("Received purchase order cannot be cancelled");
            purchases.status(c,orderId,PurchaseStatus.CANCELLED);record(c,actor,"Purchasing","CANCELLED",order.orderNumber(),"Purchase #"+orderId);return order(c,orderId);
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
            if(purchases.warehouseOwner(c,warehouseId).isPresent())rule("A customer-owned warehouse holds only that customer's goods; record customer deliveries as stock receipts");
            // Validate every line before creating any receipt or stock movement.
            for(var input:lines){
                var line=line(order,input.lineId());materialQuantity(c,line.materialId(),input.quantity());
                if(input.quantity()>line.quantity()-line.receivedQuantity())rule("Receipt exceeds the remaining purchase quantity");
            }
            long receipt=purchases.insertReceipt(c,key,orderId,warehouseId,actor);
            var unitPrices=prices.purchasePrices(c,orderId);var terms=prices.purchaseTerms(c,orderId);
            for(var input:lines){
                var line=line(order,input.lineId());
                long lot=stock.receipt(c,actor,"PO_RECEIPT:"+receipt+":"+line.id(),line.materialId(),warehouseId,input.lotCode(),input.rollCode(),input.quantity());
                purchases.receiptLine(c,receipt,line.id(),lot,input.quantity());purchases.addReceived(c,line.id(),input.quantity());
                Long price=unitPrices.get(line.id());
                if(price!=null&&terms.isPresent()&&terms.get().rateMicros()!=null)
                    pricing.recordPurchaseCost(c,line.materialId(),price,terms.get().rateMicros(),order.orderNumber());
            }
            boolean complete=purchases.lines(c,orderId).stream().allMatch(l->l.receivedQuantity()==l.quantity());
            purchases.status(c,orderId,complete?PurchaseStatus.RECEIVED:PurchaseStatus.PARTIALLY_RECEIVED);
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

    private PurchaseOrder order(Connection c,long id)throws SQLException{return purchases.find(c,id).orElseThrow(()->missing("Purchase order"));}
    private static PurchaseOrderLine line(PurchaseOrder order,long lineId){return order.lines().stream().filter(l->l.id()==lineId).findFirst().orElseThrow(()->missing("Purchase line in this order"));}
    private static void draft(PurchaseOrder order){if(order.status()!=PurchaseStatus.DRAFT)rule("Only draft purchase orders can be edited");}
    private void materialQuantity(Connection c,long material,long quantity)throws SQLException{
        var unit=purchases.materialUnit(c,material).orElseThrow(()->missing("Material"));
        if(unit==MaterialUnit.PIECE&&quantity%1000!=0)invalid("Piece quantities must be whole units (multiples of 1000)");
    }
    private static void rule(String message){throw new RegulonException(ErrorCode.BUSINESS_RULE,message);}
}
