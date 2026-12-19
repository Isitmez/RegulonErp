package com.regulon.purchasing.application;

import com.regulon.purchasing.domain.*;
import com.regulon.pricing.domain.PurchaseValuation;
import com.regulon.security.domain.Session;
import java.util.List;

public interface PurchaseServiceApi {
    PurchaseOrder createOrder(Session session,String orderNumber,long supplierId,String currency,java.time.LocalDate expected,
                                     List<PurchaseLineInput> lines,boolean place);
    void setExpected(Session session,long orderId,java.time.LocalDate expected);
    List<PurchaseSuggestion> suggestions(Session session);
    List<PurchaseOrder> createFromSuggestions(Session session,java.util.Map<Long,Long> quantities,java.util.Map<Long,Long> suppliers,java.time.LocalDate expected);
    java.util.Map<Long,LastPrice> lastPrices(Session session,long supplierId);
    java.util.Optional<String> lastCurrency(Session session,long supplierId);
    List<GoodsReceipt> receiveMany(Session session,long orderId,String receiptKey,long warehouseId,List<ReceiptLineInput> inputs);
    PurchasingOverview overview(Session session);
    PurchaseOrder create(Session session,String orderNumber,long supplierId,String currency);
    PurchaseValuation setCurrency(Session session,long orderId,String currency);
    PurchaseValuation setLinePrice(Session session,long orderId,long lineId,long unitPriceMinor);
    PurchaseOrderLine addLine(Session session,long orderId,long materialId,long quantity,long unitPriceMinor);
    PurchaseValuation valuation(Session session,long orderId);
    PurchaseOrder create(Session session,String orderNumber,long supplierId);
    PurchaseOrderLine addLine(Session session,long orderId,long materialId,long quantity);
    PurchaseOrderLine updateLine(Session session,long orderId,long lineId,long quantity);
    void removeLine(Session session,long orderId,long lineId);
    PurchaseOrder placeOrder(Session session,long orderId);
    PurchaseOrder cancel(Session session,long orderId);
    GoodsReceipt receive(Session session,long orderId,String receiptKey,long warehouseId,List<ReceiptLineInput> inputs);
    PurchaseOrder get(Session session,long orderId);
    List<PurchaseOrder> list(Session session);
    List<PurchaseOrder> list(Session session,int limit,int offset);
    GoodsReceipt getReceipt(Session session,long receiptId);
}
