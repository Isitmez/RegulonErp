package com.regulon.accounting.persistence;

import com.regulon.accounting.domain.Invoice;
import com.regulon.accounting.domain.InvoiceKind;
import com.regulon.accounting.domain.LedgerEntry;
import com.regulon.accounting.domain.LedgerEntryType;
import com.regulon.accounting.domain.PartyAccount;
import com.regulon.common.infrastructure.database.Sql;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

/** SQL mapping only; the application owns the supplied transaction. */
public final class AccountingRepository {

    // ------------------------------------------------------------------ orders to invoice

    public record OrderHead(long id, String number, String status, long partyId, String partyName) { }

    public Optional<OrderHead> customerOrder(Connection c, long orderId) throws SQLException {
        return Sql.one(c, "SELECT o.id, o.order_number, o.status, o.customer_id, cu.name FROM customer_orders o JOIN customers cu ON cu.id=o.customer_id WHERE o.id=?",
                r -> new OrderHead(r.getLong(1), r.getString(2), r.getString(3), r.getLong(4), r.getString(5)), orderId);
    }

    public Optional<OrderHead> purchaseOrder(Connection c, long orderId) throws SQLException {
        return Sql.one(c, "SELECT o.id, o.order_number, o.status, o.supplier_id, s.name FROM purchase_orders o JOIN suppliers s ON s.id=o.supplier_id WHERE o.id=?",
                r -> new OrderHead(r.getLong(1), r.getString(2), r.getString(3), r.getLong(4), r.getString(5)), orderId);
    }

    /** An order line with its price; {@code currency}/{@code unitPriceMinor} are null when unpriced, {@code rateMicros} until locked. */
    public record PricedLine(String item, long quantity, String currency, Long unitPriceMinor, Long rateMicros) { }

    public List<PricedLine> salesLines(Connection c, long orderId) throws SQLException {
        return Sql.list(c, """
                SELECT v.sku, l.quantity, p.currency, p.unit_price_minor, p.rate_micros
                FROM order_lines l JOIN product_variants v ON v.id=l.variant_id LEFT JOIN order_line_prices p ON p.order_line_id=l.id
                WHERE l.order_id=? ORDER BY l.id""",
                r -> new PricedLine(r.getString(1), r.getLong(2), r.getString(3), Sql.nullableLong(r, "unit_price_minor"), Sql.nullableLong(r, "rate_micros")), orderId);
    }

    /** Purchase lines share the order's currency and its rate, locked when the order was placed. */
    public List<PricedLine> purchaseLines(Connection c, long orderId) throws SQLException {
        return Sql.list(c, """
                SELECT m.code || ' · ' || m.name, l.quantity, t.currency, p.unit_price_minor, t.rate_micros
                FROM purchase_order_lines l JOIN materials m ON m.id=l.material_id
                LEFT JOIN purchase_line_prices p ON p.purchase_order_line_id=l.id
                LEFT JOIN purchase_order_terms t ON t.purchase_order_id=l.purchase_order_id
                WHERE l.purchase_order_id=? ORDER BY l.id""",
                r -> new PricedLine(r.getString(1), r.getLong(2), r.getString(3) == null ? "TRY" : r.getString(3),
                        Sql.nullableLong(r, "unit_price_minor"), r.getString(3) == null ? Long.valueOf(1_000_000L) : Sql.nullableLong(r, "rate_micros")), orderId);
    }

    // ------------------------------------------------------------------ invoices

    public boolean operationExists(Connection c, String key) throws SQLException {
        return Sql.exists(c, "SELECT 1 FROM commercial_invoices WHERE operation_key=? UNION ALL SELECT 1 FROM account_ledger_entries WHERE operation_key=?", key, key);
    }

    public boolean salesNumberExists(Connection c, String number) throws SQLException {
        return Sql.exists(c, "SELECT 1 FROM commercial_invoices WHERE kind='SALES' AND invoice_number=?", number);
    }

    public boolean supplierNumberExists(Connection c, long supplier, String number) throws SQLException {
        return Sql.exists(c, "SELECT 1 FROM commercial_invoices WHERE kind='PURCHASE' AND supplier_id=? AND invoice_number=?", supplier, number);
    }

    public long insertInvoice(Connection c, String number, InvoiceKind kind, long party, long order, long net, int vatBp, long vat, long total,
                              String documentCurrency, Long documentNet, String notes, String key, long actor) throws SQLException {
        boolean sales = kind == InvoiceKind.SALES;
        return Sql.insert(c, """
                INSERT INTO commercial_invoices(invoice_number, kind, customer_id, supplier_id, customer_order_id, purchase_order_id, net_minor, vat_bp,
                                                vat_minor, total_minor, document_currency, document_net_minor, notes, operation_key, issued_by)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                number, kind.name(), sales ? party : null, sales ? null : party, sales ? order : null, sales ? null : order, net, vatBp, vat, total,
                documentCurrency, documentNet, notes, key, actor);
    }

    private static final String INVOICE_SELECT = """
            SELECT i.*, coalesce(cu.name, s.name) AS party_name, coalesce(o.order_number, po.order_number) AS order_number, u.username
            FROM commercial_invoices i LEFT JOIN customers cu ON cu.id=i.customer_id LEFT JOIN suppliers s ON s.id=i.supplier_id
            LEFT JOIN customer_orders o ON o.id=i.customer_order_id LEFT JOIN purchase_orders po ON po.id=i.purchase_order_id
            JOIN users u ON u.id=i.issued_by
            """;

    public Optional<Invoice> invoice(Connection c, long id) throws SQLException {
        return Sql.one(c, INVOICE_SELECT + "WHERE i.id=?", AccountingRepository::invoice, id);
    }

    public Optional<Invoice> invoiceForCustomerOrder(Connection c, long orderId) throws SQLException {
        return Sql.one(c, INVOICE_SELECT + "WHERE i.customer_order_id=?", AccountingRepository::invoice, orderId);
    }

    public Optional<Invoice> invoiceForPurchaseOrder(Connection c, long orderId) throws SQLException {
        return Sql.one(c, INVOICE_SELECT + "WHERE i.purchase_order_id=?", AccountingRepository::invoice, orderId);
    }

    /** Newest first; {@code kind} null lists both kinds. */
    public List<Invoice> invoices(Connection c, InvoiceKind kind, int limit) throws SQLException {
        return Sql.list(c, INVOICE_SELECT + "WHERE (? IS NULL OR i.kind=?) ORDER BY i.id DESC LIMIT ?", AccountingRepository::invoice,
                kind == null ? null : kind.name(), kind == null ? null : kind.name(), limit);
    }

    private static Invoice invoice(ResultSet r) throws SQLException {
        var kind = InvoiceKind.valueOf(r.getString("kind"));
        boolean sales = kind == InvoiceKind.SALES;
        return new Invoice(r.getLong("id"), r.getString("invoice_number"), kind, r.getLong(sales ? "customer_id" : "supplier_id"), r.getString("party_name"),
                r.getLong(sales ? "customer_order_id" : "purchase_order_id"), r.getString("order_number"), r.getLong("net_minor"), r.getInt("vat_bp"),
                r.getLong("vat_minor"), r.getLong("total_minor"), r.getString("document_currency"), Sql.nullableLong(r, "document_net_minor"),
                r.getString("notes"), r.getString("username"), r.getString("issued_at"));
    }

    // ------------------------------------------------------------------ ledger

    public long insertEntry(Connection c, String key, LedgerEntryType type, long party, Long invoice, String reference, long debit, long credit,
                            String description, long actor) throws SQLException {
        boolean customer = type == LedgerEntryType.SALES_INVOICE || type == LedgerEntryType.COLLECTION;
        return Sql.insert(c, """
                INSERT INTO account_ledger_entries(operation_key, customer_id, supplier_id, entry_type, invoice_id, reference_number, debit_minor,
                                                   credit_minor, description, actor_user_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                key, customer ? party : null, customer ? null : party, type.name(), invoice, reference, debit, credit, description, actor);
    }

    private static final String ENTRY_SELECT = """
            SELECT e.*, coalesce(cu.name, s.name) AS party_name, u.username
            FROM account_ledger_entries e LEFT JOIN customers cu ON cu.id=e.customer_id LEFT JOIN suppliers s ON s.id=e.supplier_id
            JOIN users u ON u.id=e.actor_user_id
            """;

    public Optional<LedgerEntry> entry(Connection c, long id) throws SQLException {
        return Sql.one(c, ENTRY_SELECT + "WHERE e.id=?", AccountingRepository::entry, id);
    }

    /** Oldest first so a running balance can be shown; {@code party} null lists every customer (or supplier). */
    public List<LedgerEntry> customerEntries(Connection c, Long customer, int limit) throws SQLException {
        return Sql.list(c, "SELECT * FROM (" + ENTRY_SELECT + "WHERE e.customer_id IS NOT NULL AND (? IS NULL OR e.customer_id=?) ORDER BY e.id DESC LIMIT ?) ORDER BY id",
                AccountingRepository::entry, customer, customer, limit);
    }

    public List<LedgerEntry> supplierEntries(Connection c, Long supplier, int limit) throws SQLException {
        return Sql.list(c, "SELECT * FROM (" + ENTRY_SELECT + "WHERE e.supplier_id IS NOT NULL AND (? IS NULL OR e.supplier_id=?) ORDER BY e.id DESC LIMIT ?) ORDER BY id",
                AccountingRepository::entry, supplier, supplier, limit);
    }

    private static LedgerEntry entry(ResultSet r) throws SQLException {
        Long customer = Sql.nullableLong(r, "customer_id");
        return new LedgerEntry(r.getLong("id"), LedgerEntryType.valueOf(r.getString("entry_type")), customer != null ? customer : r.getLong("supplier_id"),
                r.getString("party_name"), Sql.nullableLong(r, "invoice_id"), r.getString("reference_number"), r.getLong("debit_minor"),
                r.getLong("credit_minor"), r.getString("description"), r.getString("username"), r.getString("occurred_at"));
    }

    // ------------------------------------------------------------------ accounts

    public boolean customerExists(Connection c, long id) throws SQLException { return Sql.exists(c, "SELECT 1 FROM customers WHERE id=?", id); }

    public boolean supplierExists(Connection c, long id) throws SQLException { return Sql.exists(c, "SELECT 1 FROM suppliers WHERE id=?", id); }

    /** Every customer with ledger activity or an invoice: billed (debits), collected (credits), invoice count, last movement. */
    public List<PartyAccount> customerAccounts(Connection c) throws SQLException {
        return Sql.list(c, """
                SELECT cu.id, cu.code, cu.name, coalesce(sum(e.debit_minor),0), coalesce(sum(e.credit_minor),0),
                       (SELECT count(*) FROM commercial_invoices i WHERE i.customer_id=cu.id), max(e.occurred_at)
                FROM customers cu JOIN account_ledger_entries e ON e.customer_id=cu.id GROUP BY cu.id ORDER BY cu.name""",
                r -> new PartyAccount(r.getLong(1), r.getString(2), r.getString(3), r.getLong(4), r.getLong(5), r.getInt(6), r.getString(7)));
    }

    /** Every supplier with ledger activity: billed to us (credits), paid (debits), invoice count, last movement. */
    public List<PartyAccount> supplierAccounts(Connection c) throws SQLException {
        return Sql.list(c, """
                SELECT s.id, s.code, s.name, coalesce(sum(e.credit_minor),0), coalesce(sum(e.debit_minor),0),
                       (SELECT count(*) FROM commercial_invoices i WHERE i.supplier_id=s.id), max(e.occurred_at)
                FROM suppliers s JOIN account_ledger_entries e ON e.supplier_id=s.id GROUP BY s.id ORDER BY s.name""",
                r -> new PartyAccount(r.getLong(1), r.getString(2), r.getString(3), r.getLong(4), r.getLong(5), r.getInt(6), r.getString(7)));
    }
}
