package com.regulon.purchasing.persistence;

import com.regulon.common.infrastructure.database.Sql;
import com.regulon.inventory.domain.MaterialUnit;
import com.regulon.purchasing.domain.GoodsReceipt;
import com.regulon.purchasing.domain.PurchaseOrder;
import com.regulon.purchasing.domain.PurchaseOrderLine;
import com.regulon.purchasing.domain.PurchaseStatus;
import com.regulon.purchasing.domain.ReceiptLine;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

/** JDBC mapping and persistence only. The application service owns the connection. */
public final class PurchaseRepository {

    public boolean supplierExists(Connection c, long id) throws SQLException {
        return Sql.exists(c, "SELECT 1 FROM suppliers WHERE id=?", id);
    }

    public boolean warehouseExists(Connection c, long id) throws SQLException {
        return Sql.exists(c, "SELECT 1 FROM warehouses WHERE id=?", id);
    }

    public Optional<Long> warehouseOwner(Connection c, long id) throws SQLException {
        return Sql.one(c, "SELECT customer_id FROM warehouse_owners WHERE warehouse_id=?", r -> r.getLong(1), id);
    }

    public Optional<MaterialUnit> materialUnit(Connection c, long id) throws SQLException {
        return Sql.one(c, "SELECT unit FROM materials WHERE id=?", r -> MaterialUnit.valueOf(r.getString(1)), id);
    }

    // ------------------------------------------------------------------ orders and lines

    public long insertOrder(Connection c, String number, long supplier, long actor) throws SQLException {
        return Sql.insert(c, "INSERT INTO purchase_orders(order_number, supplier_id, status, created_by) VALUES (?, ?, 'DRAFT', ?)", number, supplier, actor);
    }

    public Optional<PurchaseOrder> find(Connection c, long id) throws SQLException {
        var head = Sql.one(c, "SELECT id, order_number, supplier_id, status FROM purchase_orders WHERE id=?",
                r -> new PurchaseOrder(r.getLong(1), r.getString(2), r.getLong(3), PurchaseStatus.valueOf(r.getString(4)), List.of()), id);
        if (head.isEmpty()) return Optional.empty();
        var h = head.get();
        return Optional.of(new PurchaseOrder(h.id(), h.orderNumber(), h.supplierId(), h.status(), lines(c, id)));
    }

    public List<PurchaseOrder> list(Connection c, int limit, int offset) throws SQLException {
        var orders = new ArrayList<PurchaseOrder>();
        for (long id : Sql.list(c, "SELECT id FROM purchase_orders ORDER BY id LIMIT ? OFFSET ?", r -> r.getLong(1), limit, offset))
            orders.add(find(c, id).orElseThrow());
        return List.copyOf(orders);
    }

    public List<PurchaseOrderLine> lines(Connection c, long orderId) throws SQLException {
        return Sql.list(c, "SELECT id, purchase_order_id, material_id, quantity, received_qty FROM purchase_order_lines WHERE purchase_order_id=? ORDER BY id",
                r -> new PurchaseOrderLine(r.getLong(1), r.getLong(2), r.getLong(3), r.getLong(4), r.getLong(5)), orderId);
    }

    public long insertLine(Connection c, long order, long material, long quantity) throws SQLException {
        return Sql.insert(c, "INSERT INTO purchase_order_lines(purchase_order_id, material_id, quantity, received_qty) VALUES (?, ?, ?, 0)", order, material, quantity);
    }

    public void updateLine(Connection c, long line, long quantity) throws SQLException {
        if (Sql.update(c, "UPDATE purchase_order_lines SET quantity=? WHERE id=?", quantity, line) != 1) throw missing("Purchase line");
    }

    public void removeLine(Connection c, long line) throws SQLException {
        if (Sql.update(c, "DELETE FROM purchase_order_lines WHERE id=?", line) != 1) throw missing("Purchase line");
    }

    public void status(Connection c, long order, PurchaseStatus status) throws SQLException {
        if (Sql.update(c, "UPDATE purchase_orders SET status=? WHERE id=?", status, order) != 1) throw missing("Purchase order");
    }

    // ------------------------------------------------------------------ goods receipts

    public boolean receiptKeyExists(Connection c, String key) throws SQLException {
        return Sql.exists(c, "SELECT 1 FROM goods_receipts WHERE receipt_key=?", key);
    }

    public long insertReceipt(Connection c, String key, long order, long warehouse, long actor) throws SQLException {
        return Sql.insert(c, "INSERT INTO goods_receipts(receipt_key, purchase_order_id, warehouse_id, actor_user_id) VALUES (?, ?, ?, ?)", key, order, warehouse, actor);
    }

    public void receiptLine(Connection c, long receipt, long line, long lot, long quantity) throws SQLException {
        Sql.update(c, "INSERT INTO goods_receipt_lines(receipt_id, purchase_order_line_id, lot_id, quantity) VALUES (?, ?, ?, ?)", receipt, line, lot, quantity);
    }

    public void addReceived(Connection c, long line, long quantity) throws SQLException {
        if (Sql.update(c, "UPDATE purchase_order_lines SET received_qty=received_qty+? WHERE id=?", quantity, line) != 1) throw missing("Purchase line");
    }

    public Optional<GoodsReceipt> findReceipt(Connection c, long id) throws SQLException {
        var head = Sql.one(c, "SELECT id, receipt_key, purchase_order_id, warehouse_id, actor_user_id, received_at FROM goods_receipts WHERE id=?",
                r -> new GoodsReceipt(r.getLong(1), r.getString(2), r.getLong(3), r.getLong(4), r.getLong(5), r.getString(6), List.of()), id);
        if (head.isEmpty()) return Optional.empty();
        var h = head.get();
        return Optional.of(new GoodsReceipt(h.id(), h.receiptKey(), h.purchaseOrderId(), h.warehouseId(), h.actorUserId(), h.receivedAt(), receiptLines(c, id)));
    }

    private List<ReceiptLine> receiptLines(Connection c, long id) throws SQLException {
        return Sql.list(c, "SELECT id, purchase_order_line_id, lot_id, quantity FROM goods_receipt_lines WHERE receipt_id=? ORDER BY id",
                r -> new ReceiptLine(r.getLong(1), r.getLong(2), r.getLong(3), r.getLong(4)), id);
    }

    public boolean invoiced(Connection c, long orderId) throws SQLException {
        return Sql.exists(c, "SELECT 1 FROM commercial_invoices WHERE purchase_order_id=?", orderId);
    }
}
