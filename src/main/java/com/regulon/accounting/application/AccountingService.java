package com.regulon.accounting.application;

import com.regulon.accounting.domain.*;
import com.regulon.accounting.persistence.AccountingRepository;
import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.numbering.DocumentType;
import com.regulon.numbering.Numbering;
import com.regulon.pricing.domain.Money;
import com.regulon.security.application.Authorization;
import com.regulon.security.domain.Permission;
import com.regulon.security.domain.Session;
import java.math.RoundingMode;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import static com.regulon.activity.persistence.ActivityRepository.record;
import static com.regulon.masterdata.domain.MasterDataValidation.*;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

/**
 * Invoices and current accounts (cari hesap). An invoice covers a whole order once, at the prices and exchange rate the
 * order locked; it posts one ledger entry in the same transaction. Collections and payments settle a customer's or a
 * supplier's account. Invoices and ledger entries never change; a wrong one is corrected by a new entry.
 */
public final class AccountingService implements AccountingServiceApi {
    private final TransactionManager transactions;
    private final Authorization authorization;
    private final AccountingRepository repository;

    public AccountingService(TransactionManager transactions, Authorization authorization, AccountingRepository repository) {
        this.transactions = Objects.requireNonNull(transactions);
        this.authorization = Objects.requireNonNull(authorization);
        this.repository = Objects.requireNonNull(repository);
    }

    // ------------------------------------------------------------------ invoices

    /** What an invoice for the order would contain, and why it cannot be issued yet (if so). */
    public InvoicePreview preview(Session session, InvoiceKind kind, long orderId) {
        Objects.requireNonNull(kind, "Invoice kind is required"); id(orderId);
        return transactions.inTransaction(c -> { authorization.require(c, session, Permission.READ_OPERATIONS); return preview(c, kind, orderId); });
    }

    /**
     * Issues the sales invoice of a confirmed (or later) customer order at {@code vatBp} (e.g. 2000 = 20 %). A blank
     * number takes the next INV-0001 style number. Every line must be priced; the order cannot be cancelled afterwards.
     */
    public Invoice issueSalesInvoice(Session session, String operationKey, String invoiceNumber, long orderId, int vatBp, String notes) {
        return issue(session, InvoiceKind.SALES, operationKey, invoiceNumber, orderId, vatBp, notes);
    }

    /** Records the supplier's invoice for a placed purchase order under the supplier's own invoice number. */
    public Invoice recordPurchaseInvoice(Session session, String operationKey, String supplierInvoiceNumber, long purchaseOrderId, int vatBp, String notes) {
        if (supplierInvoiceNumber == null || supplierInvoiceNumber.isBlank()) invalid("Enter the supplier's invoice number");
        return issue(session, InvoiceKind.PURCHASE, operationKey, supplierInvoiceNumber, purchaseOrderId, vatBp, notes);
    }

    private Invoice issue(Session session, InvoiceKind kind, String operationKey, String invoiceNumber, long orderId, int vatBp, String notes) {
        id(orderId);
        String key = required(operationKey, "Invoice operation key", 128);
        String typed = invoiceNumber == null || invoiceNumber.isBlank() ? null : required(invoiceNumber, "Invoice number", 64);
        if (vatBp < 0 || vatBp > 10_000) invalid("VAT rate must be 0% to 100%");
        String note = notes == null ? "" : notes.strip();
        if (note.length() > 1000) invalid("Invoice notes can have at most 1000 characters");
        boolean sales = kind == InvoiceKind.SALES;
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_ACCOUNTS);
            if (repository.operationExists(c, key)) throw new RegulonException(ErrorCode.DUPLICATE_OPERATION, "Invoice has already been posted");
            var preview = preview(c, kind, orderId);
            if (preview.problem() != null) throw rule(preview.problem());
            String number = typed != null ? typed : Numbering.next(c, DocumentType.INVOICE, 0);
            if (sales ? repository.salesNumberExists(c, number) : repository.supplierNumberExists(c, preview.partyId(), number))
                throw new RegulonException(ErrorCode.DUPLICATE_OPERATION, "Invoice number " + number + " is already used");
            long vat = preview.vatMinor(vatBp), total = Money.add(preview.netMinor(), vat);
            long invoice = repository.insertInvoice(c, number, kind, preview.partyId(), orderId, preview.netMinor(), vatBp, vat, total,
                    preview.documentCurrency(), preview.documentNetMinor(), note, key, actor);
            String description = (sales ? "Sales invoice for order " : "Purchase invoice for PO ") + preview.orderNumber();
            repository.insertEntry(c, key, sales ? LedgerEntryType.SALES_INVOICE : LedgerEntryType.PURCHASE_INVOICE, preview.partyId(), invoice, number,
                    sales ? total : 0, sales ? 0 : total, description, actor);
            record(c, actor, "Accounting", sales ? "SALES_INVOICE_ISSUED" : "PURCHASE_INVOICE_RECORDED", number,
                    preview.partyName() + " · " + preview.orderNumber() + " · " + amount(total) + " TRY incl. VAT " + amount(vat));
            return repository.invoice(c, invoice).orElseThrow(() -> missing("Invoice"));
        });
    }

    private InvoicePreview preview(Connection c, InvoiceKind kind, long orderId) throws SQLException {
        boolean sales = kind == InvoiceKind.SALES;
        var head = (sales ? repository.customerOrder(c, orderId) : repository.purchaseOrder(c, orderId))
                .orElseThrow(() -> missing(sales ? "Order" : "Purchase order"));
        var lines = new ArrayList<InvoicePreview.Line>();
        String problem = null;
        if (head.status().equals("DRAFT") || head.status().equals("CANCELLED"))
            problem = sales ? "Only a confirmed order can be invoiced" : "Only a placed purchase order can be invoiced";
        else if ((sales ? repository.invoiceForCustomerOrder(c, orderId) : repository.invoiceForPurchaseOrder(c, orderId)).isPresent())
            problem = (sales ? "Order " : "Purchase order ") + head.number() + " is already invoiced";
        long net = 0, documentNet = 0;
        var currencies = new java.util.HashSet<String>();
        var rows = sales ? repository.salesLines(c, orderId) : repository.purchaseLines(c, orderId);
        if (rows.isEmpty() && problem == null) problem = "The order has no lines";
        for (var row : rows) {
            if (row.unitPriceMinor() == null || row.currency() == null) {
                if (problem == null) problem = row.item() + " has no price; " + (sales ? "an order is priced from the product's price list when it is confirmed"
                        : "price every line before placing the purchase order");
                continue;
            }
            if (row.rateMicros() == null) { if (problem == null) problem = "The exchange rate of " + row.item() + " is not locked yet"; continue; }
            long amount = sales ? Money.times(row.unitPriceMinor(), row.quantity()) : Money.lineTotal(row.quantity(), row.unitPriceMinor());
            long base = Money.toBase(amount, row.rateMicros());
            lines.add(new InvoicePreview.Line(row.item(), row.quantity(), row.currency(), row.unitPriceMinor(), amount, row.rateMicros(), base));
            net = Money.add(net, base); documentNet = Money.add(documentNet, amount); currencies.add(row.currency());
        }
        if (problem == null && net <= 0) problem = "The invoice total must be greater than zero";
        String currency = currencies.size() == 1 ? currencies.iterator().next() : Money.BASE;
        return new InvoicePreview(kind, orderId, head.number(), head.partyId(), head.partyName(), lines, net, currency,
                currencies.size() == 1 ? documentNet : null, problem);
    }

    public Optional<Invoice> invoiceForOrder(Session session, InvoiceKind kind, long orderId) {
        Objects.requireNonNull(kind, "Invoice kind is required"); id(orderId);
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            return kind == InvoiceKind.SALES ? repository.invoiceForCustomerOrder(c, orderId) : repository.invoiceForPurchaseOrder(c, orderId);
        });
    }

    /** The latest 500 invoices, newest first; {@code kind} null lists sales and purchase invoices together. */
    public List<Invoice> invoices(Session session, InvoiceKind kind) {
        return transactions.inTransaction(c -> { authorization.require(c, session, Permission.READ_OPERATIONS); return repository.invoices(c, kind, 500); });
    }

    // ------------------------------------------------------------------ collections and payments

    /** Money received from a customer (TRY minor units); the reference is e.g. a bank transfer or receipt number. */
    public LedgerEntry recordCollection(Session session, String operationKey, long customerId, String reference, long amountMinor, String description) {
        return settle(session, LedgerEntryType.COLLECTION, operationKey, customerId, reference, amountMinor, description);
    }

    /** Money paid to a supplier (TRY minor units). */
    public LedgerEntry recordPayment(Session session, String operationKey, long supplierId, String reference, long amountMinor, String description) {
        return settle(session, LedgerEntryType.PAYMENT, operationKey, supplierId, reference, amountMinor, description);
    }

    private LedgerEntry settle(Session session, LedgerEntryType type, String operationKey, long partyId, String reference, long amountMinor, String description) {
        id(partyId);
        boolean collection = type == LedgerEntryType.COLLECTION;
        String key = required(operationKey, "Operation key", 128);
        String ref = required(reference, "Reference", 64);
        if (amountMinor <= 0) invalid((collection ? "Collection" : "Payment") + " amount must be positive");
        Money.amount(amountMinor, "Amount");
        String text = description == null ? "" : description.strip();
        if (text.length() > 500) invalid("Description can have at most 500 characters");
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_ACCOUNTS);
            if (repository.operationExists(c, key)) throw new RegulonException(ErrorCode.DUPLICATE_OPERATION, "This entry has already been posted");
            if (collection ? !repository.customerExists(c, partyId) : !repository.supplierExists(c, partyId)) throw missing(collection ? "Customer" : "Supplier");
            long entry = repository.insertEntry(c, key, type, partyId, null, ref, collection ? 0 : amountMinor, collection ? amountMinor : 0, text, actor);
            var saved = repository.entry(c, entry).orElseThrow(() -> missing("Ledger entry"));
            record(c, actor, "Accounting", collection ? "COLLECTION_RECORDED" : "PAYMENT_RECORDED", ref, saved.partyName() + " · " + amount(amountMinor) + " TRY");
            return saved;
        });
    }

    // ------------------------------------------------------------------ accounts

    public List<PartyAccount> customerAccounts(Session session) {
        return transactions.inTransaction(c -> { authorization.require(c, session, Permission.READ_OPERATIONS); return repository.customerAccounts(c); });
    }

    public List<PartyAccount> supplierAccounts(Session session) {
        return transactions.inTransaction(c -> { authorization.require(c, session, Permission.READ_OPERATIONS); return repository.supplierAccounts(c); });
    }

    /** The latest 500 movements of a customer (or of every customer when null), oldest first. */
    public List<LedgerEntry> customerLedger(Session session, Long customerId) {
        if (customerId != null) id(customerId);
        return transactions.inTransaction(c -> { authorization.require(c, session, Permission.READ_OPERATIONS); return repository.customerEntries(c, customerId, 500); });
    }

    public List<LedgerEntry> supplierLedger(Session session, Long supplierId) {
        if (supplierId != null) id(supplierId);
        return transactions.inTransaction(c -> { authorization.require(c, session, Permission.READ_OPERATIONS); return repository.supplierEntries(c, supplierId, 500); });
    }

    private static String amount(long minor) { return java.math.BigDecimal.valueOf(minor, 2).setScale(2, RoundingMode.UNNECESSARY).toPlainString(); }

    private static RegulonException rule(String message) { return new RegulonException(ErrorCode.BUSINESS_RULE, message); }
}
