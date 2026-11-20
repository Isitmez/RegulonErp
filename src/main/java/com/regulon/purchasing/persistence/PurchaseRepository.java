package com.regulon.purchasing.persistence;

import com.regulon.inventory.domain.MaterialUnit;
import com.regulon.purchasing.domain.*;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.*;

/** JDBC mapping and persistence only. The application service owns the connection. */
public final class PurchaseRepository {
    public boolean supplierExists(Connection c, long id) throws SQLException {
        try (var s = c.prepareStatement("SELECT 1 FROM suppliers WHERE id=?")) {
            s.setLong(1,id); try (var r=s.executeQuery()) { return r.next(); }
        }
    }

    public boolean warehouseExists(Connection c, long id) throws SQLException {
        try (var s = c.prepareStatement("SELECT 1 FROM warehouses WHERE id=?")) {
            s.setLong(1,id); try (var r=s.executeQuery()) { return r.next(); }
        }
    }

    public Optional<MaterialUnit> materialUnit(Connection c,long id) throws SQLException {
        try (var s=c.prepareStatement("SELECT unit FROM materials WHERE id=?")) {
            s.setLong(1,id); try (var r=s.executeQuery()) { return r.next()? Optional.of(MaterialUnit.valueOf(r.getString(1))):Optional.empty(); }
        }
    }

    public long insertOrder(Connection c,String number,long supplier,long actor) throws SQLException {
        try (var s=c.prepareStatement("INSERT INTO purchase_orders(order_number,supplier_id,status,created_by) VALUES (?,?,'DRAFT',?)")) {
            s.setString(1,number); s.setLong(2,supplier); s.setLong(3,actor); s.executeUpdate(); return lastId(c);
        } catch(SQLException e) { throw translate(e); }
    }

    public Optional<PurchaseOrder> find(Connection c,long id) throws SQLException {
        try(var s=c.prepareStatement("SELECT id,order_number,supplier_id,status FROM purchase_orders WHERE id=?")) {
            s.setLong(1,id);
            try(var r=s.executeQuery()) {
                if (!r.next()) return Optional.empty();
                return Optional.of(new PurchaseOrder(r.getLong(1),r.getString(2),r.getLong(3),PurchaseStatus.valueOf(r.getString(4)),lines(c,id)));
            }
        }
    }

    public List<PurchaseOrder> list(Connection c,int limit,int offset) throws SQLException {
        List<Long> ids=new ArrayList<>();
        try(var s=c.prepareStatement("SELECT id FROM purchase_orders ORDER BY id LIMIT ? OFFSET ?")) {
            s.setInt(1,limit);s.setInt(2,offset);try(var r=s.executeQuery()) { while(r.next()) ids.add(r.getLong(1)); }
        }
        List<PurchaseOrder> orders=new ArrayList<>();
        for(long id:ids) orders.add(find(c,id).orElseThrow());
        return List.copyOf(orders);
    }

    public List<PurchaseOrderLine> lines(Connection c,long orderId) throws SQLException {
        List<PurchaseOrderLine> lines=new ArrayList<>();
        try(var s=c.prepareStatement("SELECT id,purchase_order_id,material_id,quantity,received_qty FROM purchase_order_lines WHERE purchase_order_id=? ORDER BY id")) {
            s.setLong(1,orderId);try(var r=s.executeQuery()) {
                while(r.next()) lines.add(new PurchaseOrderLine(r.getLong(1),r.getLong(2),r.getLong(3),r.getLong(4),r.getLong(5)));
            }
        }
        return List.copyOf(lines);
    }

    public long insertLine(Connection c,long order,long material,long quantity) throws SQLException {
        try(var s=c.prepareStatement("INSERT INTO purchase_order_lines(purchase_order_id,material_id,quantity,received_qty) VALUES (?,?,?,0)")) {
            s.setLong(1,order);s.setLong(2,material);s.setLong(3,quantity);s.executeUpdate();return lastId(c);
        }catch(SQLException e){throw translate(e);}
    }

    public void updateLine(Connection c,long line,long quantity) throws SQLException {
        try(var s=c.prepareStatement("UPDATE purchase_order_lines SET quantity=? WHERE id=?")) {
            s.setLong(1,quantity);s.setLong(2,line);if(s.executeUpdate()!=1) throw missing("Purchase line");
        }
    }

    public void removeLine(Connection c,long line) throws SQLException {
        try(var s=c.prepareStatement("DELETE FROM purchase_order_lines WHERE id=?")) {
            s.setLong(1,line);if(s.executeUpdate()!=1)throw missing("Purchase line");
        }
    }

    public void status(Connection c,long order,PurchaseStatus status) throws SQLException {
        try(var s=c.prepareStatement("UPDATE purchase_orders SET status=? WHERE id=?")) {
            s.setString(1,status.name());s.setLong(2,order);if(s.executeUpdate()!=1)throw missing("Purchase order");
        }
    }

    public boolean receiptKeyExists(Connection c,String key) throws SQLException {
        try(var s=c.prepareStatement("SELECT 1 FROM goods_receipts WHERE receipt_key=?")) {
            s.setString(1,key);try(var r=s.executeQuery()){return r.next();}
        }
    }

    public long insertReceipt(Connection c,String key,long order,long warehouse,long actor) throws SQLException {
        try(var s=c.prepareStatement("INSERT INTO goods_receipts(receipt_key,purchase_order_id,warehouse_id,actor_user_id) VALUES (?,?,?,?)")) {
            s.setString(1,key);s.setLong(2,order);s.setLong(3,warehouse);s.setLong(4,actor);s.executeUpdate();return lastId(c);
        }catch(SQLException e){throw translate(e);}
    }

    public void receiptLine(Connection c,long receipt,long line,long lot,long quantity) throws SQLException {
        try(var s=c.prepareStatement("INSERT INTO goods_receipt_lines(receipt_id,purchase_order_line_id,lot_id,quantity) VALUES (?,?,?,?)")) {
            s.setLong(1,receipt);s.setLong(2,line);s.setLong(3,lot);s.setLong(4,quantity);s.executeUpdate();
        }
    }

    public void addReceived(Connection c,long line,long quantity) throws SQLException {
        try(var s=c.prepareStatement("UPDATE purchase_order_lines SET received_qty=received_qty+? WHERE id=?")) {
            s.setLong(1,quantity);s.setLong(2,line);if(s.executeUpdate()!=1)throw missing("Purchase line");
        }
    }

    public Optional<GoodsReceipt> findReceipt(Connection c,long id) throws SQLException {
        try(var s=c.prepareStatement("SELECT id,receipt_key,purchase_order_id,warehouse_id,actor_user_id,received_at FROM goods_receipts WHERE id=?")) {
            s.setLong(1,id);try(var r=s.executeQuery()) {
                if(!r.next())return Optional.empty();
                return Optional.of(new GoodsReceipt(r.getLong(1),r.getString(2),r.getLong(3),r.getLong(4),r.getLong(5),r.getString(6),receiptLines(c,id)));
            }
        }
    }

    private List<ReceiptLine> receiptLines(Connection c,long id) throws SQLException {
        List<ReceiptLine> lines=new ArrayList<>();
        try(var s=c.prepareStatement("SELECT id,purchase_order_line_id,lot_id,quantity FROM goods_receipt_lines WHERE receipt_id=? ORDER BY id")) {
            s.setLong(1,id);try(var r=s.executeQuery()){while(r.next())lines.add(new ReceiptLine(r.getLong(1),r.getLong(2),r.getLong(3),r.getLong(4)));}
        }
        return List.copyOf(lines);
    }

    public void insertMrpLink(Connection c,long purchaseOrderId,long customerOrderId,long warehouseId,long actor) throws SQLException {
        try(var s=c.prepareStatement("INSERT INTO mrp_purchase_orders(purchase_order_id,customer_order_id,warehouse_id,created_by) VALUES (?,?,?,?)")) {
            s.setLong(1,purchaseOrderId);s.setLong(2,customerOrderId);s.setLong(3,warehouseId);s.setLong(4,actor);s.executeUpdate();
        } catch(SQLException e) { throw translate(e); }
    }

    public Optional<MrpPurchaseLink> findMrpLink(Connection c,long purchaseOrderId) throws SQLException {
        String sql="""
                SELECT m.purchase_order_id,m.customer_order_id,o.order_number,m.warehouse_id,w.name,m.created_by,m.created_at
                FROM mrp_purchase_orders m
                JOIN customer_orders o ON o.id=m.customer_order_id
                JOIN warehouses w ON w.id=m.warehouse_id
                WHERE m.purchase_order_id=?
                """;
        try(var s=c.prepareStatement(sql)) {
            s.setLong(1,purchaseOrderId);
            try(var r=s.executeQuery()) {
                if(!r.next()) return Optional.empty();
                return Optional.of(new MrpPurchaseLink(r.getLong(1),r.getLong(2),r.getString(3),r.getLong(4),r.getString(5),r.getLong(6),r.getString(7)));
            }
        }
    }

    public Map<Long,MrpPurchaseLink> listMrpLinks(Connection c) throws SQLException {
        String sql="""
                SELECT m.purchase_order_id,m.customer_order_id,o.order_number,m.warehouse_id,w.name,m.created_by,m.created_at
                FROM mrp_purchase_orders m
                JOIN customer_orders o ON o.id=m.customer_order_id
                JOIN warehouses w ON w.id=m.warehouse_id
                ORDER BY m.purchase_order_id
                """;
        Map<Long,MrpPurchaseLink> result=new LinkedHashMap<>();
        try(var s=c.prepareStatement(sql); var r=s.executeQuery()) {
            while(r.next()) {
                var link=new MrpPurchaseLink(r.getLong(1),r.getLong(2),r.getString(3),r.getLong(4),r.getString(5),r.getLong(6),r.getString(7));
                result.put(link.purchaseOrderId(),link);
            }
        }
        return Map.copyOf(result);
    }

    public List<PurchaseOrder> listByCustomerOrder(Connection c,long customerOrderId) throws SQLException {
        List<Long> ids=new ArrayList<>();
        try(var s=c.prepareStatement("SELECT purchase_order_id FROM mrp_purchase_orders WHERE customer_order_id=? ORDER BY purchase_order_id")) {
            s.setLong(1,customerOrderId);
            try(var r=s.executeQuery()) { while(r.next()) ids.add(r.getLong(1)); }
        }
        List<PurchaseOrder> orders=new ArrayList<>();
        for(long id:ids) orders.add(find(c,id).orElseThrow());
        return List.copyOf(orders);
    }

    public Map<Long,Long> openMrpOrderedQuantities(Connection c,long customerOrderId) throws SQLException {
        String sql="""
                SELECT pol.material_id, pol.quantity, pol.received_qty
                FROM mrp_purchase_orders m
                JOIN purchase_orders po ON po.id=m.purchase_order_id
                JOIN purchase_order_lines pol ON pol.purchase_order_id=po.id
                WHERE m.customer_order_id=? AND po.status IN ('DRAFT','ORDERED','PARTIALLY_RECEIVED')
                ORDER BY pol.id
                """;
        Map<Long,Long> openByMaterial=new TreeMap<>();
        try(var s=c.prepareStatement(sql)) {
            s.setLong(1,customerOrderId);
            try(var r=s.executeQuery()) {
                while(r.next()) {
                    long materialId=r.getLong(1);
                    long remaining=Math.subtractExact(r.getLong(2),r.getLong(3));
                    if(remaining>0) openByMaterial.merge(materialId,remaining,Math::addExact);
                }
            }
        }
        return Map.copyOf(openByMaterial);
    }

    public void recordOrderAudit(Connection c,long customerOrderId,String event,String detail,long actor) throws SQLException {
        try(var s=c.prepareStatement("INSERT INTO operational_audit(order_id,shipment_id,event,detail,actor_id) VALUES (?,NULL,?,?,?)")) {
            s.setLong(1,customerOrderId);s.setString(2,event);s.setString(3,detail);s.setLong(4,actor);s.executeUpdate();
        }
    }
}
