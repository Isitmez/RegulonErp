package com.regulon.accounting.application;

import com.regulon.accounting.domain.*;
import com.regulon.accounting.persistence.AccountingRepository;
import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.costing.application.CostingService;
import com.regulon.costing.domain.MinorMoney;
import com.regulon.security.application.Authorization;
import com.regulon.security.domain.Permission;
import com.regulon.security.domain.Session;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import static com.regulon.activity.persistence.ActivityRepository.record;
import static com.regulon.masterdata.domain.MasterDataValidation.*;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

public final class AccountingService {
    private final TransactionManager transactions;
    private final Authorization authorization;
    private final AccountingRepository accounting;
    private final CostingService costing;

    public AccountingService(TransactionManager transactions, Authorization authorization,
                             AccountingRepository accounting, CostingService costing) {
        this.transactions = Objects.requireNonNull(transactions);
        this.authorization = Objects.requireNonNull(authorization);
        this.accounting = Objects.requireNonNull(accounting);
        this.costing = Objects.requireNonNull(costing);
    }

    public LinePricing setOrderLinePricing(Session session, long orderLineId, long unitPriceMinor, int discountBp, int vatBp) {
        id(orderLineId);
        MinorMoney.amount(unitPriceMinor);
        PricingMath.basisPoints(discountBp, "Discount rate");
        PricingMath.basisPoints(vatBp, "VAT rate");
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_ORDERS);
            var line = accounting.findOrderLine(c, orderLineId).orElseThrow(() -> missing("Order line"));
            if ("CANCELLED".equals(line.orderStatus())) {
                throw rule("Cannot set pricing on a cancelled order");
            }
            if (accounting.findInvoiceByCustomerOrder(c, line.orderId()).isPresent()) {
                throw rule("Cannot change pricing of an already invoiced customer order");
            }
            LinePricing pricing = PricingMath.forWholeUnits(orderLineId, line.quantity(), unitPriceMinor, discountBp, vatBp);
            accounting.upsertOrderLinePricing(c, pricing, actor);
            record(c, actor, "Accounting", "ORDER_LINE_PRICED", line.orderNumber(),
                    "Line #" + orderLineId + "; unit " + unitPriceMinor + " minor TRY; discount " + discountBp + " bp; VAT " + vatBp + " bp; total " + pricing.totalMinor());
            return pricing;
        });
    }

    public Map<Long, LinePricing> orderLinePricings(Session session, long orderId) {
        id(orderId);
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            accounting.findOrderHeader(c, orderId).orElseThrow(() -> missing("Order"));
            return accounting.orderLinePricings(c, orderId);
        });
    }

    public LinePricing setPurchaseLinePricing(Session session, long purchaseLineId, long unitPriceMinor, int discountBp, int vatBp) {
        id(purchaseLineId);
        MinorMoney.amount(unitPriceMinor);
        PricingMath.basisPoints(discountBp, "Discount rate");
        PricingMath.basisPoints(vatBp, "VAT rate");
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_PURCHASING);
            var line = accounting.findPurchaseLine(c, purchaseLineId).orElseThrow(() -> missing("Purchase line"));
            if ("CANCELLED".equals(line.orderStatus())) {
                throw rule("Cannot set pricing on a cancelled purchase order");
            }
            if (accounting.findInvoiceByPurchaseOrder(c, line.purchaseOrderId()).isPresent()) {
                throw rule("Cannot change pricing of an already invoiced purchase order");
            }
            LinePricing pricing = PricingMath.forScaledMaterialUnits(purchaseLineId, line.quantity(), unitPriceMinor, discountBp, vatBp);
            accounting.upsertPurchaseLinePricing(c, pricing, actor);
            record(c, actor, "Accounting", "PURCHASE_LINE_PRICED", line.orderNumber(),
                    "Line #" + purchaseLineId + "; unit " + unitPriceMinor + " minor TRY; discount " + discountBp + " bp; VAT " + vatBp + " bp; total " + pricing.totalMinor());
            return pricing;
        });
    }

    public Map<Long, LinePricing> purchaseLinePricings(Session session, long purchaseOrderId) {
        id(purchaseOrderId);
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            accounting.findPurchaseHeader(c, purchaseOrderId).orElseThrow(() -> missing("Purchase order"));
            return accounting.purchaseLinePricings(c, purchaseOrderId);
        });
    }

    public Map<Long, Long> latestMaterialPurchasePrices(Session session) {
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            return accounting.latestMaterialPurchasePrices(c);
        });
    }

    public OrderProfitability orderProfitability(Session session, long orderId) {
        id(orderId);
        var costSummary = costing.orderSummary(session, orderId);
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            accounting.findOrderHeader(c, orderId).orElseThrow(() -> missing("Order"));
            int totalLines = accounting.countOrderLines(c, orderId);
            var pricings = accounting.orderLinePricings(c, orderId);
            long gross = 0L, discount = 0L, net = 0L, vat = 0L, total = 0L;
            for (var p : pricings.values()) {
                gross = MinorMoney.add(gross, p.grossMinor());
                discount = MinorMoney.add(discount, p.discountMinor());
                net = MinorMoney.add(net, p.netMinor());
                vat = MinorMoney.add(vat, p.vatMinor());
                total = MinorMoney.add(total, p.totalMinor());
            }
            long estimatedCost = costSummary.estimatedTotalMinor();
            long actualCost = costSummary.actualTotalMinor();
            long estimatedProfit = Math.subtractExact(net, estimatedCost);
            long actualProfit = Math.subtractExact(net, actualCost);
            int marginBp = PricingMath.marginBasisPoints(net, actualProfit);
            var existingInvoice = accounting.findInvoiceByCustomerOrder(c, orderId);
            return new OrderProfitability(
                    orderId,
                    totalLines,
                    pricings.size(),
                    gross,
                    discount,
                    net,
                    vat,
                    total,
                    costSummary.productionCount(),
                    costSummary.estimatedProductionCount(),
                    costSummary.materialCostedProductionCount(),
                    estimatedCost,
                    actualCost,
                    estimatedProfit,
                    actualProfit,
                    marginBp,
                    existingInvoice.isPresent(),
                    existingInvoice.map(CommercialInvoice::invoiceNumber).orElse(null),
                    MinorMoney.CURRENCY);
        });
    }

    public CommercialInvoice issueSalesInvoice(Session session, String operationKey, String invoiceNumber,
                                               long customerOrderId, String notes) {
        id(customerOrderId);
        String key = required(operationKey, "Invoice operation key", 128);
        String number = code(invoiceNumber);
        String cleanNotes = optional(notes, "Invoice notes", 1000);
        if (cleanNotes == null) cleanNotes = "";
        final String resolvedNotes = cleanNotes;
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_COSTING);
            if (accounting.invoiceOperationKeyExists(c, key) || accounting.ledgerOperationKeyExists(c, key)) {
                throw new RegulonException(ErrorCode.DUPLICATE_OPERATION, "Invoice operation key has already been posted");
            }
            var order = accounting.findOrderHeader(c, customerOrderId).orElseThrow(() -> missing("Order"));
            if ("DRAFT".equals(order.status()) || "CANCELLED".equals(order.status())) {
                throw rule("Sales invoice requires a confirmed, in-production or fulfilled customer order");
            }
            if (accounting.findInvoiceByCustomerOrder(c, customerOrderId).isPresent()) {
                throw new RegulonException(ErrorCode.DUPLICATE_OPERATION, "A sales invoice has already been issued for this order");
            }
            int lineCount = accounting.countOrderLines(c, customerOrderId);
            var pricings = accounting.orderLinePricings(c, customerOrderId);
            if (lineCount == 0 || pricings.size() != lineCount) {
                throw rule("All customer order lines must have a sales price before issuing an invoice");
            }
            long gross = 0L, discount = 0L, net = 0L, vat = 0L, total = 0L;
            for (var p : pricings.values()) {
                gross = MinorMoney.add(gross, p.grossMinor());
                discount = MinorMoney.add(discount, p.discountMinor());
                net = MinorMoney.add(net, p.netMinor());
                vat = MinorMoney.add(vat, p.vatMinor());
                total = MinorMoney.add(total, p.totalMinor());
            }
            if (total <= 0) {
                throw rule("Invoice total must be greater than zero");
            }
            long invoiceId = accounting.insertInvoice(c, number, "SALES", "CUSTOMER", order.customerId(),
                    customerOrderId, null, gross, discount, net, vat, total, resolvedNotes, key, actor);
            accounting.insertLedgerEntry(c, key, "CUSTOMER", order.customerId(), "SALES_INVOICE", invoiceId,
                    number, total, 0L, "Sales invoice for order " + order.orderNumber(), actor);
            record(c, actor, "Accounting", "SALES_INVOICE_ISSUED", number,
                    "Customer #" + order.customerId() + " (" + order.customerName() + "); Order " + order.orderNumber() + "; Total minor TRY " + total);
            accounting.recordOrderAudit(c, customerOrderId, "SALES_INVOICE_ISSUED",
                    number + " (Total minor TRY " + total + ")", actor);
            return accounting.findInvoice(c, invoiceId).orElseThrow(() -> missing("Commercial invoice"));
        });
    }

    public CommercialInvoice issuePurchaseInvoice(Session session, String operationKey, String invoiceNumber,
                                                  long purchaseOrderId, String notes) {
        id(purchaseOrderId);
        String key = required(operationKey, "Invoice operation key", 128);
        String number = code(invoiceNumber);
        String cleanNotes = optional(notes, "Invoice notes", 1000);
        if (cleanNotes == null) cleanNotes = "";
        final String resolvedNotes = cleanNotes;
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_COSTING);
            if (accounting.invoiceOperationKeyExists(c, key) || accounting.ledgerOperationKeyExists(c, key)) {
                throw new RegulonException(ErrorCode.DUPLICATE_OPERATION, "Invoice operation key has already been posted");
            }
            var po = accounting.findPurchaseHeader(c, purchaseOrderId).orElseThrow(() -> missing("Purchase order"));
            if ("DRAFT".equals(po.status()) || "CANCELLED".equals(po.status())) {
                throw rule("Purchase invoice requires an ordered or received purchase order");
            }
            if (accounting.findInvoiceByPurchaseOrder(c, purchaseOrderId).isPresent()) {
                throw new RegulonException(ErrorCode.DUPLICATE_OPERATION, "A purchase invoice has already been issued for this purchase order");
            }
            int lineCount = accounting.countPurchaseLines(c, purchaseOrderId);
            var pricings = accounting.purchaseLinePricings(c, purchaseOrderId);
            if (lineCount == 0 || pricings.size() != lineCount) {
                throw rule("All purchase order lines must have a unit purchase price before issuing an invoice");
            }
            long gross = 0L, discount = 0L, net = 0L, vat = 0L, total = 0L;
            for (var p : pricings.values()) {
                gross = MinorMoney.add(gross, p.grossMinor());
                discount = MinorMoney.add(discount, p.discountMinor());
                net = MinorMoney.add(net, p.netMinor());
                vat = MinorMoney.add(vat, p.vatMinor());
                total = MinorMoney.add(total, p.totalMinor());
            }
            if (total <= 0) {
                throw rule("Invoice total must be greater than zero");
            }
            long invoiceId = accounting.insertInvoice(c, number, "PURCHASE", "SUPPLIER", po.supplierId(),
                    null, purchaseOrderId, gross, discount, net, vat, total, resolvedNotes, key, actor);
            accounting.insertLedgerEntry(c, key, "SUPPLIER", po.supplierId(), "PURCHASE_INVOICE", invoiceId,
                    number, 0L, total, "Purchase invoice for PO " + po.orderNumber(), actor);
            record(c, actor, "Accounting", "PURCHASE_INVOICE_ISSUED", number,
                    "Supplier #" + po.supplierId() + " (" + po.supplierName() + "); PO " + po.orderNumber() + "; Total minor TRY " + total);
            return accounting.findInvoice(c, invoiceId).orElseThrow(() -> missing("Commercial invoice"));
        });
    }

    public AccountLedgerEntry recordCustomerCollection(Session session, String operationKey, long customerId,
                                                       String referenceNumber, long amountMinor, String description) {
        id(customerId);
        String key = required(operationKey, "Collection operation key", 128);
        String ref = code(referenceNumber);
        if (amountMinor <= 0) invalid("Collection amount must be positive");
        MinorMoney.amount(amountMinor);
        String desc = required(description, "Collection description", 500);
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_COSTING);
            if (accounting.ledgerOperationKeyExists(c, key)) {
                throw new RegulonException(ErrorCode.DUPLICATE_OPERATION, "Collection operation key has already been posted");
            }
            if (!accounting.customerExists(c, customerId)) throw missing("Customer");
            long entryId = accounting.insertLedgerEntry(c, key, "CUSTOMER", customerId, "COLLECTION", null,
                    ref, 0L, amountMinor, desc, actor);
            record(c, actor, "Accounting", "CUSTOMER_COLLECTION", ref,
                    "Customer #" + customerId + "; amount minor TRY " + amountMinor + "; " + desc);
            return accounting.findLedgerEntry(c, entryId).orElseThrow(() -> missing("Account ledger entry"));
        });
    }

    public AccountLedgerEntry recordSupplierPayment(Session session, String operationKey, long supplierId,
                                                    String referenceNumber, long amountMinor, String description) {
        id(supplierId);
        String key = required(operationKey, "Payment operation key", 128);
        String ref = code(referenceNumber);
        if (amountMinor <= 0) invalid("Payment amount must be positive");
        MinorMoney.amount(amountMinor);
        String desc = required(description, "Payment description", 500);
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_COSTING);
            if (accounting.ledgerOperationKeyExists(c, key)) {
                throw new RegulonException(ErrorCode.DUPLICATE_OPERATION, "Payment operation key has already been posted");
            }
            if (!accounting.supplierExists(c, supplierId)) throw missing("Supplier");
            long entryId = accounting.insertLedgerEntry(c, key, "SUPPLIER", supplierId, "PAYMENT", null,
                    ref, amountMinor, 0L, desc, actor);
            record(c, actor, "Accounting", "SUPPLIER_PAYMENT", ref,
                    "Supplier #" + supplierId + "; amount minor TRY " + amountMinor + "; " + desc);
            return accounting.findLedgerEntry(c, entryId).orElseThrow(() -> missing("Account ledger entry"));
        });
    }

    public List<CommercialInvoice> listInvoices(Session session, int limit, int offset) {
        page(limit, offset);
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            return accounting.listInvoices(c, limit, offset);
        });
    }

    public Optional<CommercialInvoice> invoiceForCustomerOrder(Session session, long customerOrderId) {
        id(customerOrderId);
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            return accounting.findInvoiceByCustomerOrder(c, customerOrderId);
        });
    }

    public Optional<CommercialInvoice> invoiceForPurchaseOrder(Session session, long purchaseOrderId) {
        id(purchaseOrderId);
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            return accounting.findInvoiceByPurchaseOrder(c, purchaseOrderId);
        });
    }

    public List<PartyAccountSummary> customerAccounts(Session session) {
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            return accounting.customerAccountSummaries(c);
        });
    }

    public List<PartyAccountSummary> supplierAccounts(Session session) {
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            return accounting.supplierAccountSummaries(c);
        });
    }

    public List<AccountLedgerEntry> customerLedger(Session session, Long customerId, int limit, int offset) {
        page(limit, offset);
        if (customerId != null) id(customerId);
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            return accounting.listLedgerEntries(c, "CUSTOMER", customerId, limit, offset);
        });
    }

    public List<AccountLedgerEntry> supplierLedger(Session session, Long supplierId, int limit, int offset) {
        page(limit, offset);
        if (supplierId != null) id(supplierId);
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            return accounting.listLedgerEntries(c, "SUPPLIER", supplierId, limit, offset);
        });
    }

    private static RegulonException rule(String message) {
        return new RegulonException(ErrorCode.BUSINESS_RULE, message);
    }
}
