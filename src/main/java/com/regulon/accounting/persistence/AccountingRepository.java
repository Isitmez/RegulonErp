package com.regulon.accounting.persistence;

import com.regulon.accounting.domain.*;
import com.regulon.costing.domain.MinorMoney;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Types;
import java.util.*;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.*;

public final class AccountingRepository {

    public record OrderLineInfo(long lineId, long orderId, String orderNumber, String orderStatus, long quantity) { }

    public record PurchaseLineInfo(long lineId, long purchaseOrderId, String orderNumber, String orderStatus, long materialId, long quantity) { }

    public record OrderHeader(long id, String orderNumber, long customerId, String customerName, String status) { }

    public record PurchaseHeader(long id, String orderNumber, long supplierId, String supplierName, String status) { }

    public Optional<OrderLineInfo> findOrderLine(Connection c, long orderLineId) throws SQLException {
        String sql = """
                SELECT l.id, l.order_id, o.order_number, o.status, l.quantity
                FROM order_lines l
                JOIN customer_orders o ON o.id = l.order_id
                WHERE l.id = ?
                """;
        try (var s = c.prepareStatement(sql)) {
            s.setLong(1, orderLineId);
            try (var r = s.executeQuery()) {
                if (!r.next()) return Optional.empty();
                return Optional.of(new OrderLineInfo(r.getLong(1), r.getLong(2), r.getString(3), r.getString(4), r.getLong(5)));
            }
        }
    }

    public Optional<PurchaseLineInfo> findPurchaseLine(Connection c, long purchaseLineId) throws SQLException {
        String sql = """
                SELECT l.id, l.purchase_order_id, po.order_number, po.status, l.material_id, l.quantity
                FROM purchase_order_lines l
                JOIN purchase_orders po ON po.id = l.purchase_order_id
                WHERE l.id = ?
                """;
        try (var s = c.prepareStatement(sql)) {
            s.setLong(1, purchaseLineId);
            try (var r = s.executeQuery()) {
                if (!r.next()) return Optional.empty();
                return Optional.of(new PurchaseLineInfo(r.getLong(1), r.getLong(2), r.getString(3), r.getString(4), r.getLong(5), r.getLong(6)));
            }
        }
    }

    public Optional<OrderHeader> findOrderHeader(Connection c, long orderId) throws SQLException {
        String sql = """
                SELECT o.id, o.order_number, o.customer_id, cu.name, o.status
                FROM customer_orders o
                JOIN customers cu ON cu.id = o.customer_id
                WHERE o.id = ?
                """;
        try (var s = c.prepareStatement(sql)) {
            s.setLong(1, orderId);
            try (var r = s.executeQuery()) {
                if (!r.next()) return Optional.empty();
                return Optional.of(new OrderHeader(r.getLong(1), r.getString(2), r.getLong(3), r.getString(4), r.getString(5)));
            }
        }
    }

    public Optional<PurchaseHeader> findPurchaseHeader(Connection c, long purchaseOrderId) throws SQLException {
        String sql = """
                SELECT po.id, po.order_number, po.supplier_id, sp.name, po.status
                FROM purchase_orders po
                JOIN suppliers sp ON sp.id = po.supplier_id
                WHERE po.id = ?
                """;
        try (var s = c.prepareStatement(sql)) {
            s.setLong(1, purchaseOrderId);
            try (var r = s.executeQuery()) {
                if (!r.next()) return Optional.empty();
                return Optional.of(new PurchaseHeader(r.getLong(1), r.getString(2), r.getLong(3), r.getString(4), r.getString(5)));
            }
        }
    }

    public int countOrderLines(Connection c, long orderId) throws SQLException {
        try (var s = c.prepareStatement("SELECT COUNT(*) FROM order_lines WHERE order_id = ?")) {
            s.setLong(1, orderId);
            try (var r = s.executeQuery()) { return r.next() ? r.getInt(1) : 0; }
        }
    }

    public int countPurchaseLines(Connection c, long purchaseOrderId) throws SQLException {
        try (var s = c.prepareStatement("SELECT COUNT(*) FROM purchase_order_lines WHERE purchase_order_id = ?")) {
            s.setLong(1, purchaseOrderId);
            try (var r = s.executeQuery()) { return r.next() ? r.getInt(1) : 0; }
        }
    }

    public void upsertOrderLinePricing(Connection c, LinePricing p, long actor) throws SQLException {
        String sql = """
                INSERT INTO order_line_pricing(
                    order_line_id, unit_price_minor, discount_bp, vat_bp,
                    gross_minor, discount_minor, net_minor, vat_minor, total_minor, currency, updated_by, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, strftime('%Y-%m-%dT%H:%M:%fZ','now'))
                ON CONFLICT(order_line_id) DO UPDATE SET
                    unit_price_minor = excluded.unit_price_minor,
                    discount_bp = excluded.discount_bp,
                    vat_bp = excluded.vat_bp,
                    gross_minor = excluded.gross_minor,
                    discount_minor = excluded.discount_minor,
                    net_minor = excluded.net_minor,
                    vat_minor = excluded.vat_minor,
                    total_minor = excluded.total_minor,
                    updated_by = excluded.updated_by,
                    updated_at = excluded.updated_at
                """;
        try (var s = c.prepareStatement(sql)) {
            s.setLong(1, p.lineId());
            s.setLong(2, p.unitPriceMinor());
            s.setInt(3, p.discountBp());
            s.setInt(4, p.vatBp());
            s.setLong(5, p.grossMinor());
            s.setLong(6, p.discountMinor());
            s.setLong(7, p.netMinor());
            s.setLong(8, p.vatMinor());
            s.setLong(9, p.totalMinor());
            s.setString(10, p.currency());
            s.setLong(11, actor);
            s.executeUpdate();
        } catch (SQLException e) {
            throw translate(e);
        }
    }

    public void upsertPurchaseLinePricing(Connection c, LinePricing p, long actor) throws SQLException {
        String sql = """
                INSERT INTO purchase_line_pricing(
                    purchase_order_line_id, unit_price_minor, discount_bp, vat_bp,
                    gross_minor, discount_minor, net_minor, vat_minor, total_minor, currency, updated_by, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, strftime('%Y-%m-%dT%H:%M:%fZ','now'))
                ON CONFLICT(purchase_order_line_id) DO UPDATE SET
                    unit_price_minor = excluded.unit_price_minor,
                    discount_bp = excluded.discount_bp,
                    vat_bp = excluded.vat_bp,
                    gross_minor = excluded.gross_minor,
                    discount_minor = excluded.discount_minor,
                    net_minor = excluded.net_minor,
                    vat_minor = excluded.vat_minor,
                    total_minor = excluded.total_minor,
                    updated_by = excluded.updated_by,
                    updated_at = excluded.updated_at
                """;
        try (var s = c.prepareStatement(sql)) {
            s.setLong(1, p.lineId());
            s.setLong(2, p.unitPriceMinor());
            s.setInt(3, p.discountBp());
            s.setInt(4, p.vatBp());
            s.setLong(5, p.grossMinor());
            s.setLong(6, p.discountMinor());
            s.setLong(7, p.netMinor());
            s.setLong(8, p.vatMinor());
            s.setLong(9, p.totalMinor());
            s.setString(10, p.currency());
            s.setLong(11, actor);
            s.executeUpdate();
        } catch (SQLException e) {
            throw translate(e);
        }
    }

    public Map<Long, LinePricing> orderLinePricings(Connection c, long orderId) throws SQLException {
        String sql = """
                SELECT l.id, l.quantity, p.unit_price_minor, p.discount_bp, p.vat_bp
                FROM order_line_pricing p
                JOIN order_lines l ON l.id = p.order_line_id
                WHERE l.order_id = ?
                ORDER BY l.id
                """;
        Map<Long, LinePricing> result = new LinkedHashMap<>();
        try (var s = c.prepareStatement(sql)) {
            s.setLong(1, orderId);
            try (var r = s.executeQuery()) {
                while (r.next()) {
                    long lineId = r.getLong(1);
                    long qty = r.getLong(2);
                    long unitPrice = r.getLong(3);
                    int discountBp = r.getInt(4);
                    int vatBp = r.getInt(5);
                    result.put(lineId, PricingMath.forWholeUnits(lineId, qty, unitPrice, discountBp, vatBp));
                }
            }
        }
        return Map.copyOf(result);
    }

    public Map<Long, LinePricing> purchaseLinePricings(Connection c, long purchaseOrderId) throws SQLException {
        String sql = """
                SELECT l.id, l.quantity, p.unit_price_minor, p.discount_bp, p.vat_bp
                FROM purchase_line_pricing p
                JOIN purchase_order_lines l ON l.id = p.purchase_order_line_id
                WHERE l.purchase_order_id = ?
                ORDER BY l.id
                """;
        Map<Long, LinePricing> result = new LinkedHashMap<>();
        try (var s = c.prepareStatement(sql)) {
            s.setLong(1, purchaseOrderId);
            try (var r = s.executeQuery()) {
                while (r.next()) {
                    long lineId = r.getLong(1);
                    long qty = r.getLong(2);
                    long unitPrice = r.getLong(3);
                    int discountBp = r.getInt(4);
                    int vatBp = r.getInt(5);
                    result.put(lineId, PricingMath.forScaledMaterialUnits(lineId, qty, unitPrice, discountBp, vatBp));
                }
            }
        }
        return Map.copyOf(result);
    }

    public Map<Long, Long> latestMaterialPurchasePrices(Connection c) throws SQLException {
        String sql = """
                SELECT l.material_id, p.unit_price_minor
                FROM purchase_line_pricing p
                JOIN purchase_order_lines l ON l.id = p.purchase_order_line_id
                JOIN purchase_orders po ON po.id = l.purchase_order_id
                WHERE po.status <> 'CANCELLED'
                ORDER BY p.updated_at ASC, l.id ASC
                """;
        Map<Long, Long> latest = new TreeMap<>();
        try (var s = c.prepareStatement(sql); var r = s.executeQuery()) {
            while (r.next()) {
                latest.put(r.getLong(1), r.getLong(2));
            }
        }
        return Map.copyOf(latest);
    }

    public boolean invoiceOperationKeyExists(Connection c, String operationKey) throws SQLException {
        try (var s = c.prepareStatement("SELECT 1 FROM commercial_invoices WHERE operation_key = ?")) {
            s.setString(1, operationKey);
            try (var r = s.executeQuery()) { return r.next(); }
        }
    }

    public boolean ledgerOperationKeyExists(Connection c, String operationKey) throws SQLException {
        try (var s = c.prepareStatement("SELECT 1 FROM account_ledger_entries WHERE operation_key = ?")) {
            s.setString(1, operationKey);
            try (var r = s.executeQuery()) { return r.next(); }
        }
    }

    public Optional<CommercialInvoice> findInvoiceByCustomerOrder(Connection c, long customerOrderId) throws SQLException {
        try (var s = c.prepareStatement("SELECT id FROM commercial_invoices WHERE customer_order_id = ?")) {
            s.setLong(1, customerOrderId);
            try (var r = s.executeQuery()) {
                if (!r.next()) return Optional.empty();
                return findInvoice(c, r.getLong(1));
            }
        }
    }

    public Optional<CommercialInvoice> findInvoiceByPurchaseOrder(Connection c, long purchaseOrderId) throws SQLException {
        try (var s = c.prepareStatement("SELECT id FROM commercial_invoices WHERE purchase_order_id = ?")) {
            s.setLong(1, purchaseOrderId);
            try (var r = s.executeQuery()) {
                if (!r.next()) return Optional.empty();
                return findInvoice(c, r.getLong(1));
            }
        }
    }

    public long insertInvoice(Connection c, String invoiceNumber, String kind, String partyType, long partyId,
                              Long customerOrderId, Long purchaseOrderId, long grossMinor, long discountMinor,
                              long netMinor, long vatMinor, long totalMinor, String notes, String operationKey,
                              long actor) throws SQLException {
        String sql = """
                INSERT INTO commercial_invoices(
                    invoice_number, kind, party_type, party_id, customer_order_id, purchase_order_id,
                    gross_minor, discount_minor, net_minor, vat_minor, total_minor, currency, notes, operation_key, issued_by
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'TRY', ?, ?, ?)
                """;
        try (var s = c.prepareStatement(sql)) {
            s.setString(1, invoiceNumber);
            s.setString(2, kind);
            s.setString(3, partyType);
            s.setLong(4, partyId);
            if (customerOrderId == null) s.setNull(5, Types.BIGINT); else s.setLong(5, customerOrderId);
            if (purchaseOrderId == null) s.setNull(6, Types.BIGINT); else s.setLong(6, purchaseOrderId);
            s.setLong(7, grossMinor);
            s.setLong(8, discountMinor);
            s.setLong(9, netMinor);
            s.setLong(10, vatMinor);
            s.setLong(11, totalMinor);
            s.setString(12, notes);
            s.setString(13, operationKey);
            s.setLong(14, actor);
            s.executeUpdate();
            return lastId(c);
        } catch (SQLException e) {
            throw translate(e);
        }
    }

    public Optional<CommercialInvoice> findInvoice(Connection c, long id) throws SQLException {
        String sql = """
                SELECT i.id, i.invoice_number, i.kind, i.party_type, i.party_id,
                       CASE WHEN i.party_type = 'CUSTOMER'
                            THEN (SELECT name FROM customers WHERE id = i.party_id)
                            ELSE (SELECT name FROM suppliers WHERE id = i.party_id)
                       END AS party_name,
                       i.customer_order_id, i.purchase_order_id,
                       CASE WHEN i.customer_order_id IS NOT NULL
                            THEN (SELECT order_number FROM customer_orders WHERE id = i.customer_order_id)
                            ELSE (SELECT order_number FROM purchase_orders WHERE id = i.purchase_order_id)
                       END AS source_order_number,
                       i.gross_minor, i.discount_minor, i.net_minor, i.vat_minor, i.total_minor,
                       i.currency, i.notes, i.issued_by, i.issued_at
                FROM commercial_invoices i
                WHERE i.id = ?
                """;
        try (var s = c.prepareStatement(sql)) {
            s.setLong(1, id);
            try (var r = s.executeQuery()) {
                if (!r.next()) return Optional.empty();
                return Optional.of(mapInvoice(r));
            }
        }
    }

    public List<CommercialInvoice> listInvoices(Connection c, int limit, int offset) throws SQLException {
        String sql = """
                SELECT i.id, i.invoice_number, i.kind, i.party_type, i.party_id,
                       CASE WHEN i.party_type = 'CUSTOMER'
                            THEN (SELECT name FROM customers WHERE id = i.party_id)
                            ELSE (SELECT name FROM suppliers WHERE id = i.party_id)
                       END AS party_name,
                       i.customer_order_id, i.purchase_order_id,
                       CASE WHEN i.customer_order_id IS NOT NULL
                            THEN (SELECT order_number FROM customer_orders WHERE id = i.customer_order_id)
                            ELSE (SELECT order_number FROM purchase_orders WHERE id = i.purchase_order_id)
                       END AS source_order_number,
                       i.gross_minor, i.discount_minor, i.net_minor, i.vat_minor, i.total_minor,
                       i.currency, i.notes, i.issued_by, i.issued_at
                FROM commercial_invoices i
                ORDER BY i.id DESC
                LIMIT ? OFFSET ?
                """;
        List<CommercialInvoice> out = new ArrayList<>();
        try (var s = c.prepareStatement(sql)) {
            s.setInt(1, limit);
            s.setInt(2, offset);
            try (var r = s.executeQuery()) {
                while (r.next()) out.add(mapInvoice(r));
            }
        }
        return List.copyOf(out);
    }

    private static CommercialInvoice mapInvoice(java.sql.ResultSet r) throws SQLException {
        long coVal = r.getLong(7);
        Long customerOrderId = r.wasNull() ? null : coVal;
        long poVal = r.getLong(8);
        Long purchaseOrderId = r.wasNull() ? null : poVal;
        return new CommercialInvoice(
                r.getLong(1), r.getString(2), r.getString(3), r.getString(4), r.getLong(5),
                Objects.toString(r.getString(6), "—"),
                customerOrderId, purchaseOrderId,
                Objects.toString(r.getString(9), "—"),
                r.getLong(10), r.getLong(11), r.getLong(12), r.getLong(13), r.getLong(14),
                r.getString(15), r.getString(16), r.getLong(17), r.getString(18));
    }

    public long insertLedgerEntry(Connection c, String operationKey, String partyType, long partyId,
                                  String entryType, Long invoiceId, String referenceNumber,
                                  long debitMinor, long creditMinor, String description, long actor) throws SQLException {
        String sql = """
                INSERT INTO account_ledger_entries(
                    operation_key, party_type, party_id, entry_type, invoice_id,
                    reference_number, debit_minor, credit_minor, currency, description, actor_user_id
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'TRY', ?, ?)
                """;
        try (var s = c.prepareStatement(sql)) {
            s.setString(1, operationKey);
            s.setString(2, partyType);
            s.setLong(3, partyId);
            s.setString(4, entryType);
            if (invoiceId == null) s.setNull(5, Types.BIGINT); else s.setLong(5, invoiceId);
            s.setString(6, referenceNumber);
            s.setLong(7, debitMinor);
            s.setLong(8, creditMinor);
            s.setString(9, description);
            s.setLong(10, actor);
            s.executeUpdate();
            return lastId(c);
        } catch (SQLException e) {
            throw translate(e);
        }
    }

    public Optional<AccountLedgerEntry> findLedgerEntry(Connection c, long id) throws SQLException {
        String sql = """
                SELECT e.id, e.party_type, e.party_id,
                       CASE WHEN e.party_type = 'CUSTOMER'
                            THEN (SELECT name FROM customers WHERE id = e.party_id)
                            ELSE (SELECT name FROM suppliers WHERE id = e.party_id)
                       END AS party_name,
                       e.entry_type, e.invoice_id, e.reference_number,
                       e.debit_minor, e.credit_minor, e.currency, e.description, e.actor_user_id, e.occurred_at
                FROM account_ledger_entries e
                WHERE e.id = ?
                """;
        try (var s = c.prepareStatement(sql)) {
            s.setLong(1, id);
            try (var r = s.executeQuery()) {
                if (!r.next()) return Optional.empty();
                return Optional.of(mapLedgerEntry(r));
            }
        }
    }

    public List<AccountLedgerEntry> listLedgerEntries(Connection c, String partyType, Long partyId, int limit, int offset) throws SQLException {
        StringBuilder sql = new StringBuilder("""
                SELECT e.id, e.party_type, e.party_id,
                       CASE WHEN e.party_type = 'CUSTOMER'
                            THEN (SELECT name FROM customers WHERE id = e.party_id)
                            ELSE (SELECT name FROM suppliers WHERE id = e.party_id)
                       END AS party_name,
                       e.entry_type, e.invoice_id, e.reference_number,
                       e.debit_minor, e.credit_minor, e.currency, e.description, e.actor_user_id, e.occurred_at
                FROM account_ledger_entries e
                WHERE e.party_type = ?
                """);
        if (partyId != null) sql.append(" AND e.party_id = ?");
        sql.append(" ORDER BY e.id DESC LIMIT ? OFFSET ?");
        List<AccountLedgerEntry> out = new ArrayList<>();
        try (var s = c.prepareStatement(sql.toString())) {
            int idx = 1;
            s.setString(idx++, partyType);
            if (partyId != null) s.setLong(idx++, partyId);
            s.setInt(idx++, limit);
            s.setInt(idx, offset);
            try (var r = s.executeQuery()) {
                while (r.next()) out.add(mapLedgerEntry(r));
            }
        }
        return List.copyOf(out);
    }

    private static AccountLedgerEntry mapLedgerEntry(java.sql.ResultSet r) throws SQLException {
        long invVal = r.getLong(6);
        Long invoiceId = r.wasNull() ? null : invVal;
        return new AccountLedgerEntry(
                r.getLong(1), r.getString(2), r.getLong(3),
                Objects.toString(r.getString(4), "—"),
                r.getString(5), invoiceId, r.getString(7),
                r.getLong(8), r.getLong(9), r.getString(10),
                r.getString(11), r.getLong(12), r.getString(13));
    }

    public List<PartyAccountSummary> customerAccountSummaries(Connection c) throws SQLException {
        String sql = """
                SELECT cu.id, cu.code, cu.name,
                       (SELECT COUNT(*) FROM commercial_invoices i WHERE i.party_type = 'CUSTOMER' AND i.party_id = cu.id) AS inv_count
                FROM customers cu
                ORDER BY cu.id
                """;
        List<PartyAccountSummary> out = new ArrayList<>();
        try (var s = c.prepareStatement(sql); var r = s.executeQuery()) {
            while (r.next()) {
                long customerId = r.getLong(1);
                String code = r.getString(2);
                String name = r.getString(3);
                int invCount = r.getInt(4);
                long[] totals = sumPartyLedger(c, "CUSTOMER", customerId);
                long balance = Math.subtractExact(totals[0], totals[1]); // Debit - Credit
                out.add(new PartyAccountSummary("CUSTOMER", customerId, code, name, totals[0], totals[1], balance, invCount, MinorMoney.CURRENCY));
            }
        }
        return List.copyOf(out);
    }

    public List<PartyAccountSummary> supplierAccountSummaries(Connection c) throws SQLException {
        String sql = """
                SELECT sp.id, sp.code, sp.name,
                       (SELECT COUNT(*) FROM commercial_invoices i WHERE i.party_type = 'SUPPLIER' AND i.party_id = sp.id) AS inv_count
                FROM suppliers sp
                ORDER BY sp.id
                """;
        List<PartyAccountSummary> out = new ArrayList<>();
        try (var s = c.prepareStatement(sql); var r = s.executeQuery()) {
            while (r.next()) {
                long supplierId = r.getLong(1);
                String code = r.getString(2);
                String name = r.getString(3);
                int invCount = r.getInt(4);
                long[] totals = sumPartyLedger(c, "SUPPLIER", supplierId);
                long balance = Math.subtractExact(totals[1], totals[0]); // Credit - Debit
                out.add(new PartyAccountSummary("SUPPLIER", supplierId, code, name, totals[0], totals[1], balance, invCount, MinorMoney.CURRENCY));
            }
        }
        return List.copyOf(out);
    }

    private static long[] sumPartyLedger(Connection c, String partyType, long partyId) throws SQLException {
        String sql = "SELECT debit_minor, credit_minor FROM account_ledger_entries WHERE party_type = ? AND party_id = ? ORDER BY id";
        long debit = 0L;
        long credit = 0L;
        try (var s = c.prepareStatement(sql)) {
            s.setString(1, partyType);
            s.setLong(2, partyId);
            try (var r = s.executeQuery()) {
                while (r.next()) {
                    debit = MinorMoney.add(debit, r.getLong(1));
                    credit = MinorMoney.add(credit, r.getLong(2));
                }
            }
        }
        return new long[]{debit, credit};
    }

    public boolean customerExists(Connection c, long customerId) throws SQLException {
        try (var s = c.prepareStatement("SELECT 1 FROM customers WHERE id = ?")) {
            s.setLong(1, customerId);
            try (var r = s.executeQuery()) { return r.next(); }
        }
    }

    public boolean supplierExists(Connection c, long supplierId) throws SQLException {
        try (var s = c.prepareStatement("SELECT 1 FROM suppliers WHERE id = ?")) {
            s.setLong(1, supplierId);
            try (var r = s.executeQuery()) { return r.next(); }
        }
    }

    public void recordOrderAudit(Connection c, long customerOrderId, String event, String detail, long actor) throws SQLException {
        try (var s = c.prepareStatement("INSERT INTO operational_audit(order_id,shipment_id,event,detail,actor_id) VALUES (?,NULL,?,?,?)")) {
            s.setLong(1, customerOrderId);
            s.setString(2, event);
            s.setString(3, detail);
            s.setLong(4, actor);
            s.executeUpdate();
        }
    }
}
