package com.regulon.purchasing.application;

import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.inventory.application.StockPosting;
import com.regulon.inventory.domain.MaterialUnit;
import com.regulon.purchasing.domain.*;
import com.regulon.purchasing.persistence.PurchaseRepository;
import com.regulon.purchasing.persistence.PurchasePlanningRepository;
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
public final class PurchaseService implements PurchaseServiceApi {
    private final TransactionManager transactions;
    private final Authorization authorization;
    private final PurchaseRepository purchases;
    private final StockPosting stock;
    private final PricingRepository prices;
    private final PricingEngine pricing;
    private final PurchasePlanningRepository planning;

    public PurchaseService(TransactionManager transactions,Authorization authorization,PurchaseRepository purchases,StockPosting stock,
                           PricingRepository prices,PricingEngine pricing,PurchasePlanningRepository planning) {
        this.transactions=Objects.requireNonNull(transactions);this.authorization=Objects.requireNonNull(authorization);
        this.purchases=Objects.requireNonNull(purchases);this.stock=Objects.requireNonNull(stock);
        this.prices=Objects.requireNonNull(prices);this.pricing=Objects.requireNonNull(pricing);this.planning=Objects.requireNonNull(planning);
    }

    // ------------------------------------------------------------------ one-step orders, suggestions and overview

    /** Creates a purchase order with currency, expected date and all its lines in one transaction, optionally placing it. */
    public PurchaseOrder createOrder(Session session,String orderNumber,long supplierId,String currency,java.time.LocalDate expected,
                                     List<PurchaseLineInput> lines,boolean place) {
        String number=code(orderNumber);id(supplierId);String code=Currency.code(currency);
        if(lines==null||lines.isEmpty()||lines.size()>200||lines.stream().anyMatch(Objects::isNull))invalid("A purchase order needs 1 to 200 lines");
        var materials=new HashSet<Long>(); for(var line:lines) if(!materials.add(line.materialId()))invalid("Each material can occur once per purchase order");
        return transactions.inTransaction(c->{
            long actor=authorization.require(c,session,Permission.MANAGE_PURCHASING);
            return createIn(c,actor,number,supplierId,code,expected,lines,place);
        });
    }

    private PurchaseOrder createIn(Connection c,long actor,String number,long supplierId,String currency,java.time.LocalDate expected,List<PurchaseLineInput> lines,boolean place)throws SQLException{
        if(!purchases.supplierExists(c,supplierId))throw missing("Supplier");
        if(!prices.currencyExists(c,currency))throw missing("Currency");
        long orderId=purchases.insertOrder(c,number,supplierId,actor);
        prices.savePurchaseTerms(c,orderId,currency,null);
        planning.saveExpected(c,orderId,expected);
        for(var line:lines) {
            materialQuantity(c,line.materialId(),line.quantity());
            long id=purchases.insertLine(c,orderId,line.materialId(),line.quantity());
            if(line.unitPriceMinor()!=null)prices.savePurchasePrice(c,id,line.unitPriceMinor());
        }
        if(place) { purchases.status(c,orderId,PurchaseStatus.ORDERED); prices.savePurchaseTerms(c,orderId,currency,pricing.requireRate(c,currency,pricing.today())); }
        record(c,actor,"Purchasing","CREATED",number,lines.size()+" line(s) in "+currency+(place?"; placed":""));
        return order(c,orderId);
    }

    public void setExpected(Session session,long orderId,java.time.LocalDate expected) {
        id(orderId);
        transactions.inTransaction(c->{
            long actor=authorization.require(c,session,Permission.MANAGE_PURCHASING);var order=order(c,orderId);
            if(order.status()==PurchaseStatus.CANCELLED||order.status()==PurchaseStatus.RECEIVED)rule("Only open purchase orders get an expected date");
            planning.saveExpected(c,orderId,expected);record(c,actor,"Purchasing","EXPECTED_SET",order.orderNumber(),String.valueOf(expected));return null;
        });
    }

    /**
     * Materials that open production (planned, preparing or cutting) still needs beyond company stock and open purchase
     * orders. Materials a customer supplies from their own warehouse are left out for that customer's productions.
     */
    public List<PurchaseSuggestion> suggestions(Session session) {
        return transactions.inTransaction(c->{authorization.require(c,session,Permission.READ_OPERATIONS);return suggestions(c);});
    }

    private List<PurchaseSuggestion> suggestions(Connection c)throws SQLException{
        var supplied=planning.customerSupplied(c);
        var need=new java.util.LinkedHashMap<Long,Long>();
        for(var n:planning.needs(c)) {
            if(supplied.contains(n.customerId()+":"+n.materialId()))continue;
            long net=Math.max(0,n.gross()-n.reserved());
            if(net>0)need.merge(n.materialId(),net,Math::addExact);
        }
        var result=new java.util.ArrayList<PurchaseSuggestion>();
        for(var entry:need.entrySet()) {
            long available=planning.available(c,entry.getKey()),onOrder=planning.onOrder(c,entry.getKey());
            long shortage=entry.getValue()-available-onOrder;
            if(shortage<=0)continue;
            var material=planning.material(c,entry.getKey()).orElseThrow();
            long suggested=Math.ceilDiv(shortage,1_000L)*1_000L;
            var last=planning.lastPurchase(c,entry.getKey());
            result.add(new PurchaseSuggestion(material.id(),material.code(),material.name(),material.unit(),entry.getValue(),available,onOrder,shortage,suggested,
                    last.map(PurchasePlanningRepository.LastPurchase::supplierId).orElse(null),last.map(PurchasePlanningRepository.LastPurchase::supplier).orElse(null),
                    last.map(PurchasePlanningRepository.LastPurchase::currency).orElse(null),last.map(PurchasePlanningRepository.LastPurchase::unitPriceMinor).orElse(null)));
        }
        result.sort(java.util.Comparator.comparing(PurchaseSuggestion::code));
        return result;
    }

    /**
     * Turns chosen suggestions into draft purchase orders, one per supplier, in the supplier's last currency with the
     * last price when it was in that currency. {@code quantities} and {@code suppliers} are keyed by material id.
     */
    public List<PurchaseOrder> createFromSuggestions(Session session,java.util.Map<Long,Long> quantities,java.util.Map<Long,Long> suppliers,java.time.LocalDate expected) {
        if(quantities==null||quantities.isEmpty())invalid("Choose at least one material");
        Objects.requireNonNull(suppliers,"suppliers");
        var bySupplier=new java.util.TreeMap<Long,java.util.LinkedHashMap<Long,Long>>();
        for(var entry:quantities.entrySet()) {
            id(entry.getKey());PurchaseValidation.quantity(entry.getValue());
            Long supplier=suppliers.get(entry.getKey()); if(supplier==null)invalid("Choose a supplier for every material");
            bySupplier.computeIfAbsent(id(supplier),k->new java.util.LinkedHashMap<>()).put(entry.getKey(),entry.getValue());
        }
        return transactions.inTransaction(c->{
            long actor=authorization.require(c,session,Permission.MANAGE_PURCHASING);
            var created=new java.util.ArrayList<PurchaseOrder>(); int index=0;
            for(var group:bySupplier.entrySet()) {
                String currency=planning.lastCurrency(c,group.getKey()).orElse(Money.BASE);
                var last=planning.lastPrices(c,group.getKey());
                var lines=new java.util.ArrayList<PurchaseLineInput>();
                for(var line:group.getValue().entrySet()) {
                    var price=last.get(line.getKey());
                    lines.add(new PurchaseLineInput(line.getKey(),line.getValue(),price!=null&&price.currency().equals(currency)?price.unitPriceMinor():null));
                }
                created.add(createIn(c,actor,com.regulon.numbering.Numbering.next(c,com.regulon.numbering.DocumentType.PURCHASE,index++),group.getKey(),currency,expected,lines,false));
            }
            return List.copyOf(created);
        });
    }

    public java.util.Map<Long,LastPrice> lastPrices(Session session,long supplierId) {
        id(supplierId);
        return transactions.inTransaction(c->{authorization.require(c,session,Permission.READ_OPERATIONS);return java.util.Map.copyOf(planning.lastPrices(c,supplierId));});
    }

    public java.util.Optional<String> lastCurrency(Session session,long supplierId) {
        id(supplierId);
        return transactions.inTransaction(c->{authorization.require(c,session,Permission.READ_OPERATIONS);return planning.lastCurrency(c,supplierId);});
    }

    /**
     * Receives several rolls at once: a purchase line may appear several times (one entry per roll); the n-th roll of
     * every line goes on the n-th receipt, all in one transaction. Totals per line may not exceed what is still open.
     */
    public List<GoodsReceipt> receiveMany(Session session,long orderId,String receiptKey,long warehouseId,List<ReceiptLineInput> inputs) {
        id(orderId);id(warehouseId);String key=required(receiptKey,"Receipt key",120);
        if(inputs==null||inputs.isEmpty()||inputs.size()>2000||inputs.stream().anyMatch(Objects::isNull))invalid("A receipt needs 1 to 2000 rolls");
        var rounds=new java.util.ArrayList<java.util.List<ReceiptLineInput>>(); var seen=new java.util.HashMap<Long,Integer>();
        for(var input:inputs) {
            int round=seen.merge(input.lineId(),1,Integer::sum)-1;
            while(rounds.size()<=round)rounds.add(new java.util.ArrayList<>());
            rounds.get(round).add(input);
        }
        return transactions.inTransaction(c->{
            long actor=authorization.require(c,session,Permission.MANAGE_PURCHASING);
            var order=order(c,orderId); var totals=new java.util.HashMap<Long,Long>();
            for(var input:inputs)totals.merge(input.lineId(),input.quantity(),Math::addExact);
            for(var entry:totals.entrySet()) { var line=line(order,entry.getKey()); if(entry.getValue()>line.quantity()-line.receivedQuantity())rule("Receipt exceeds the remaining purchase quantity"); }
            var receipts=new java.util.ArrayList<GoodsReceipt>();
            for(int i=0;i<rounds.size();i++) receipts.add(receiveIn(c,actor,orderId,rounds.size()==1?key:key+"-"+(i+1),warehouseId,rounds.get(i)));
            return List.copyOf(receipts);
        });
    }

    /** Purchase orders with supplier, value, expected date and receipt progress, plus purchase suggestions. */
    public PurchasingOverview overview(Session session) {
        return transactions.inTransaction(c->{
            authorization.require(c,session,Permission.READ_OPERATIONS);
            var rows=new java.util.ArrayList<PurchasingOverview.PurchaseRow>();
            for(var order:purchases.list(c,500,0)) {
                long ordered=order.lines().stream().mapToLong(PurchaseOrderLine::quantity).sum(),received=order.lines().stream().mapToLong(PurchaseOrderLine::receivedQuantity).sum();
                rows.add(new PurchasingOverview.PurchaseRow(order,planning.supplierName(c,order.supplierId()).orElse("#"+order.supplierId()),valuation(c,order),
                        planning.expected(c,order.id()).orElse(null),ordered,received));
            }
            java.util.Collections.reverse(rows);
            return new PurchasingOverview(rows,suggestions(c));
        });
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
            record(c,actor,"Purchasing","LINE_ADDED",order.orderNumber(),lineText(c,materialId,quantity)+" at "+java.math.BigDecimal.valueOf(unitPriceMinor,2).toPlainString()+" per unit");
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

    /** "FLEECE-300 · 300 m" for the activity history. */
    private String lineText(Connection c,long materialId,long quantity) throws SQLException {
        var material=planning.material(c,materialId).orElseThrow();
        return material.code()+" · "+com.regulon.inventory.domain.StockQuantities.describe(quantity,material.unit());
    }

    public PurchaseOrderLine addLine(Session session,long orderId,long materialId,long quantity) {
        id(orderId);id(materialId);PurchaseValidation.quantity(quantity);
        return transactions.inTransaction(c->{
            long actor=authorization.require(c,session,Permission.MANAGE_PURCHASING);var order=order(c,orderId);draft(order);
            materialQuantity(c,materialId,quantity);
            long line=purchases.insertLine(c,orderId,materialId,quantity);record(c,actor,"Purchasing","LINE_ADDED",order.orderNumber(),lineText(c,materialId,quantity));return line(order(c,orderId),line);
        });
    }

    public PurchaseOrderLine updateLine(Session session,long orderId,long lineId,long quantity) {
        id(orderId);id(lineId);PurchaseValidation.quantity(quantity);
        return transactions.inTransaction(c->{
            long actor=authorization.require(c,session,Permission.MANAGE_PURCHASING);PurchaseOrder order=order(c,orderId);draft(order);
            PurchaseOrderLine line=line(order,lineId);materialQuantity(c,line.materialId(),quantity);
            purchases.updateLine(c,lineId,quantity);
            var material=planning.material(c,line.materialId()).orElseThrow();
            record(c,actor,"Purchasing","LINE_UPDATED",order.orderNumber(),material.code()+" · "+com.regulon.inventory.domain.StockQuantities.describe(line.quantity(),material.unit())
                    +" → "+com.regulon.inventory.domain.StockQuantities.describe(quantity,material.unit()));return line(order(c,orderId),lineId);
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
            if(purchases.invoiced(c,orderId))rule("An invoiced purchase order cannot be cancelled");
            purchases.status(c,orderId,PurchaseStatus.CANCELLED);record(c,actor,"Purchasing","CANCELLED",order.orderNumber(),"Purchase #"+orderId);return order(c,orderId);
        });
    }

    public GoodsReceipt receive(Session session,long orderId,String receiptKey,long warehouseId,List<ReceiptLineInput> inputs) {
        id(orderId);id(warehouseId);String key=required(receiptKey,"Receipt key",128);
        if(inputs==null||inputs.isEmpty()||inputs.size()>500||inputs.stream().anyMatch(Objects::isNull))invalid("Receipt must contain 1 to 500 valid lines");
        List<ReceiptLineInput> lines=List.copyOf(inputs);var ids=new HashSet<Long>();
        for(var input:lines)if(!ids.add(input.lineId()))invalid("A purchase line can occur once per receipt");
        return transactions.inTransaction(c->receiveIn(c,authorization.require(c,session,Permission.MANAGE_PURCHASING),orderId,key,warehouseId,lines));
    }

    private GoodsReceipt receiveIn(Connection c,long actor,long orderId,String key,long warehouseId,List<ReceiptLineInput> lines)throws SQLException{
        {
            if(purchases.receiptKeyExists(c,key))throw new RegulonException(ErrorCode.DUPLICATE_OPERATION,"Receipt key has already been posted");
            PurchaseOrder order=order(c,orderId);
            if(order.status()!=PurchaseStatus.ORDERED&&order.status()!=PurchaseStatus.PARTIALLY_RECEIVED)rule("Purchase order is not open for receiving");
            if(!purchases.warehouseExists(c,warehouseId))throw missing("Warehouse");
            if(purchases.warehouseOwner(c,warehouseId).isPresent())rule("A customer-owned warehouse holds only that customer's goods; record customer deliveries as stock receipts");
            // Validate every line before creating any receipt or stock movement.
            for(var input:lines){
                var line=line(order,input.lineId());materialQuantity(c,line.materialId(),input.quantity());
                if(input.quantity()>line.quantity()-line.receivedQuantity())rule("Receipt exceeds the remaining purchase quantity");
                stock.checkShade(c,line.materialId(),warehouseId,input.lotCode(),input.rollCode(),input.shade());
            }
            long receipt=purchases.insertReceipt(c,key,orderId,warehouseId,actor);
            var unitPrices=prices.purchasePrices(c,orderId);var terms=prices.purchaseTerms(c,orderId);
            for(var input:lines){
                var line=line(order,input.lineId());
                long lot=stock.receipt(c,actor,"PO_RECEIPT:"+receipt+":"+line.id(),line.materialId(),warehouseId,input.lotCode(),input.rollCode(),input.quantity(),input.shade());
                purchases.receiptLine(c,receipt,line.id(),lot,input.quantity());purchases.addReceived(c,line.id(),input.quantity());
                Long price=unitPrices.get(line.id());
                if(price!=null&&terms.isPresent()&&terms.get().rateMicros()!=null)
                    pricing.recordPurchaseCost(c,line.materialId(),price,terms.get().rateMicros(),order.orderNumber());
            }
            boolean complete=purchases.lines(c,orderId).stream().allMatch(l->l.receivedQuantity()==l.quantity());
            purchases.status(c,orderId,complete?PurchaseStatus.RECEIVED:PurchaseStatus.PARTIALLY_RECEIVED);
            return purchases.findReceipt(c,receipt).orElseThrow(()->missing("Goods receipt"));
        }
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
