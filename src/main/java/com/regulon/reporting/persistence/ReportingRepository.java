package com.regulon.reporting.persistence;

import com.regulon.inventory.domain.MaterialUnit;
import com.regulon.production.domain.ProductionStatus;
import com.regulon.reporting.domain.*;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Read-only projections over persisted records; no independent transaction or commits. */
public final class ReportingRepository {
    public boolean orderExists(Connection connection,long id)throws SQLException {
        try(var statement=connection.prepareStatement("SELECT 1 FROM customer_orders WHERE id=?")) {
            statement.setLong(1,id);try(var row=statement.executeQuery()){return row.next();}
        }
    }
    public boolean productionExists(Connection connection,long id)throws SQLException {
        try(var statement=connection.prepareStatement("SELECT 1 FROM production_orders WHERE id=?")) {
            statement.setLong(1,id);try(var row=statement.executeQuery()){return row.next();}
        }
    }
    public boolean warehouseExists(Connection connection,long id)throws SQLException {
        try(var statement=connection.prepareStatement("SELECT 1 FROM warehouses WHERE id=?")) {
            statement.setLong(1,id);try(var row=statement.executeQuery()){return row.next();}
        }
    }

    public List<OrderFulfillmentLine> orderFulfillment(Connection connection,long orderId,int limit,int offset)throws SQLException {
        try(var statement=connection.prepareStatement("""
                SELECT l.id,l.variant_id,v.sku,l.quantity,
                    coalesce((SELECT sum(i.quantity) FROM shipment_items i
                        JOIN shipments s ON s.id=i.shipment_id AND s.status='POSTED'
                        JOIN finished_stock f ON f.id=i.finished_stock_id
                        JOIN production_orders p ON p.id=f.production_order_id WHERE p.order_line_id=l.id),0) AS shipped
                FROM order_lines l JOIN product_variants v ON v.id=l.variant_id
                WHERE l.order_id=? ORDER BY l.id LIMIT ? OFFSET ?
                """)) {
            statement.setLong(1,orderId);statement.setInt(2,limit);statement.setInt(3,offset);
            var result=new ArrayList<OrderFulfillmentLine>();
            try(var row=statement.executeQuery()) {
                while(row.next())result.add(new OrderFulfillmentLine(row.getLong(1),row.getLong(2),row.getString(3),
                        row.getLong(4),row.getLong(5),row.getLong(4)-row.getLong(5)));
            }
            return List.copyOf(result);
        }
    }

    public Optional<ProductionOverview> productionOverview(Connection connection,long productionId)throws SQLException {
        // Each independent stage is aggregated in its own subquery, preventing fan-out across records.
        try(var statement=connection.prepareStatement("""
                SELECT p.id,p.production_number,p.status,p.quantity,
                    coalesce((SELECT sum(c.completed_qty) FROM cutting_records c WHERE c.production_order_id=p.id AND c.status='COMPLETED'),0),
                    coalesce((SELECT sum(s.received_qty) FROM sewing_records s WHERE s.production_order_id=p.id),0),
                    coalesce((SELECT sum(s.completed_qty) FROM sewing_records s WHERE s.production_order_id=p.id),0),
                    coalesce((SELECT sum(s.rejected_qty) FROM sewing_records s WHERE s.production_order_id=p.id),0),
                    coalesce((SELECT sum(q.inspected_qty) FROM quality_inspections q WHERE q.production_order_id=p.id),0),
                    coalesce((SELECT sum(q.accepted_qty) FROM quality_inspections q WHERE q.production_order_id=p.id),0),
                    coalesce((SELECT sum(q.rejected_qty) FROM quality_inspections q WHERE q.production_order_id=p.id),0),
                    coalesce((SELECT sum(f.approved_qty) FROM finished_stock f WHERE f.production_order_id=p.id),0),
                    coalesce((SELECT sum(f.shipped_qty) FROM finished_stock f WHERE f.production_order_id=p.id),0)
                FROM production_orders p WHERE p.id=?
                """)) {
            statement.setLong(1,productionId);try(var row=statement.executeQuery()) {
                if(!row.next())return Optional.empty();
                long valid=row.getLong(7),accepted=row.getLong(10),rejected=row.getLong(11);
                return Optional.of(new ProductionOverview(row.getLong(1),row.getString(2),ProductionStatus.valueOf(row.getString(3)),
                        row.getLong(4),row.getLong(5),row.getLong(6),valid,row.getLong(8),row.getLong(9),accepted,rejected,
                        valid-accepted-rejected,row.getLong(12),row.getLong(13)));
            }
        }
    }

    public List<InventoryBalance> inventoryBalances(Connection connection,long warehouse,int limit,int offset)throws SQLException {
        try(var statement=connection.prepareStatement("""
                SELECT m.id,m.code,m.name,m.unit,coalesce(sum(l.physical_qty),0),coalesce(sum(l.reserved_qty),0)
                FROM materials m LEFT JOIN stock_lots l ON l.material_id=m.id AND l.warehouse_id=?
                GROUP BY m.id ORDER BY m.id LIMIT ? OFFSET ?
                """)) {
            statement.setLong(1,warehouse);statement.setInt(2,limit);statement.setInt(3,offset);
            var result=new ArrayList<InventoryBalance>();try(var row=statement.executeQuery()) {
                while(row.next())result.add(new InventoryBalance(row.getLong(1),row.getString(2),row.getString(3),
                        MaterialUnit.valueOf(row.getString(4)),warehouse,row.getLong(5),row.getLong(6),row.getLong(5)-row.getLong(6)));
            }
            return List.copyOf(result);
        }
    }

    public List<FabricTrace> fabricTrace(Connection connection,long production,int limit,int offset)throws SQLException {
        record TraceRow(long cuttingId,String cuttingNumber,long allocationId,long lotId,long materialId,
                        String materialCode,long warehouseId,String lotCode,String rollCode,long gross,long waste) { }
        var rows=new ArrayList<TraceRow>();
        try(var statement=connection.prepareStatement("""
                SELECT c.id,c.cutting_number,a.id,l.id,l.material_id,m.code,l.warehouse_id,l.lot_code,l.roll_code,x.gross_qty,x.waste_qty
                FROM cutting_consumptions x JOIN cutting_allocations a ON a.id=x.allocation_id
                JOIN cutting_records c ON c.id=x.cutting_record_id JOIN stock_lots l ON l.id=a.lot_id
                JOIN materials m ON m.id=l.material_id WHERE c.production_order_id=? ORDER BY c.id,a.id LIMIT ? OFFSET ?
                """)) {
            statement.setLong(1,production);statement.setInt(2,limit);statement.setInt(3,offset);
            try(var row=statement.executeQuery()) {
                while(row.next())rows.add(new TraceRow(row.getLong(1),row.getString(2),row.getLong(3),row.getLong(4),row.getLong(5),
                        row.getString(6),row.getLong(7),row.getString(8),row.getString(9),row.getLong(10),row.getLong(11)));
            }
        }
        var result=new ArrayList<FabricTrace>();
        for(var row:rows)result.add(new FabricTrace(row.cuttingId(),row.cuttingNumber(),row.allocationId(),row.lotId(),row.materialId(),
                row.materialCode(),row.warehouseId(),row.lotCode(),row.rollCode(),row.gross(),row.waste(),
                receiptKeys(connection,row.lotId(),row.cuttingId(),row.allocationId())));
        return List.copyOf(result);
    }

    private List<String> receiptKeys(Connection connection,long lot,long cutting,long allocation)throws SQLException {
        try(var statement=connection.prepareStatement("""
                SELECT DISTINCT r.id,r.receipt_key FROM goods_receipt_lines l JOIN goods_receipts r ON r.id=l.receipt_id
                JOIN stock_movements receipt ON receipt.operation_key='PO_RECEIPT:'||r.id||':'||l.purchase_order_line_id
                    AND receipt.lot_id=l.lot_id AND receipt.kind='RECEIPT'
                JOIN stock_movements consumption ON consumption.operation_key=?
                    AND consumption.lot_id=l.lot_id AND consumption.kind='RESERVATION_CONSUMPTION'
                WHERE l.lot_id=? AND receipt.id<consumption.id ORDER BY r.id
                """)) {
            statement.setString(1,"CUT_CONSUME:"+cutting+":"+allocation);statement.setLong(2,lot);var keys=new ArrayList<String>();
            try(var row=statement.executeQuery()){while(row.next())keys.add(row.getString(2));}
            return List.copyOf(keys);
        }
    }

    public List<SecurityAuditEvent> securityAudit(Connection connection,int limit,int offset)throws SQLException {
        try(var statement=connection.prepareStatement("SELECT id,actor_user_id,event_type,subject_user_id,occurred_at FROM security_audit ORDER BY id LIMIT ? OFFSET ?")) {
            statement.setInt(1,limit);statement.setInt(2,offset);var result=new ArrayList<SecurityAuditEvent>();
            try(var row=statement.executeQuery()) {
                while(row.next()) {
                    long actor=row.getLong(2);Long actorId=row.wasNull()?null:actor;
                    long subject=row.getLong(4);Long subjectId=row.wasNull()?null:subject;
                    result.add(new SecurityAuditEvent(row.getLong(1),actorId,row.getString(3),subjectId,row.getLong(5)));
                }
            }
            return List.copyOf(result);
        }
    }
}
