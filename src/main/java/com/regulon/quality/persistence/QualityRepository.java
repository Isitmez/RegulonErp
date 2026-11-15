package com.regulon.quality.persistence;

import com.regulon.quality.domain.*;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.*;

/** JDBC mapping only. Every method uses the service-owned transaction connection. */
public final class QualityRepository {
    public record SewingSource(long id, long productionOrderId, long completedQuantity,
                               long variantId, String productionStatus) { }

    public Optional<SewingSource> sewing(Connection connection, long id) throws SQLException {
        try (var statement = connection.prepareStatement("""
                SELECT s.id,s.production_order_id,s.completed_qty,l.variant_id,p.status
                FROM sewing_records s JOIN production_orders p ON p.id=s.production_order_id
                JOIN order_lines l ON l.id=p.order_line_id WHERE s.id=?
                """)) {
            statement.setLong(1,id);
            try (var row=statement.executeQuery()) {
                return row.next() ? Optional.of(new SewingSource(row.getLong(1),row.getLong(2),row.getLong(3),
                        row.getLong(4),row.getString(5))) : Optional.empty();
            }
        }
    }

    public boolean productionExists(Connection connection,long id) throws SQLException {
        try(var statement=connection.prepareStatement("SELECT 1 FROM production_orders WHERE id=?")) {
            statement.setLong(1,id);try(var row=statement.executeQuery()) { return row.next(); }
        }
    }

    public boolean warehouseExists(Connection connection,long id) throws SQLException {
        try(var statement=connection.prepareStatement("SELECT 1 FROM warehouses WHERE id=?")) {
            statement.setLong(1,id);try(var row=statement.executeQuery()) { return row.next(); }
        }
    }

    public long inspectedFromSewing(Connection connection,long sewingId) throws SQLException {
        try(var statement=connection.prepareStatement("SELECT coalesce(sum(inspected_qty),0) FROM quality_inspections WHERE sewing_record_id=?")) {
            statement.setLong(1,sewingId);try(var row=statement.executeQuery()) { row.next();return row.getLong(1); }
        }
    }

    public QualityInspection insert(Connection connection,String number,long sewing,long production,long warehouse,
                                    long quantity,long actor) throws SQLException {
        try(var statement=connection.prepareStatement("""
                INSERT INTO quality_inspections(inspection_number,sewing_record_id,production_order_id,warehouse_id,
                    inspected_qty,accepted_qty,rejected_qty,status,created_by) VALUES (?,?,?,?,?,0,0,'PENDING',?)
                """)) {
            statement.setString(1,number);statement.setLong(2,sewing);statement.setLong(3,production);
            statement.setLong(4,warehouse);statement.setLong(5,quantity);statement.setLong(6,actor);statement.executeUpdate();
            return find(connection,lastId(connection)).orElseThrow(()->new SQLException("Inserted quality inspection missing"));
        } catch(SQLException failure) { throw translate(failure); }
    }

    public Optional<QualityInspection> find(Connection connection,long id) throws SQLException {
        try(var statement=connection.prepareStatement("SELECT * FROM quality_inspections WHERE id=?")) {
            statement.setLong(1,id);try(var row=statement.executeQuery()) { return row.next()?Optional.of(map(row)):Optional.empty(); }
        }
    }

    public List<QualityInspection> list(Connection connection,long production,int limit,int offset) throws SQLException {
        try(var statement=connection.prepareStatement("SELECT * FROM quality_inspections WHERE production_order_id=? ORDER BY id LIMIT ? OFFSET ?")) {
            statement.setLong(1,production);statement.setInt(2,limit);statement.setInt(3,offset);
            var result=new ArrayList<QualityInspection>();try(var row=statement.executeQuery()) { while(row.next())result.add(map(row)); }
            return List.copyOf(result);
        }
    }

    public boolean operationExists(Connection connection,String key) throws SQLException {
        try(var statement=connection.prepareStatement("SELECT 1 FROM quality_decisions WHERE operation_key=?")) {
            statement.setString(1,key);try(var row=statement.executeQuery()) { return row.next(); }
        }
    }

    public void update(Connection connection,long id,long accepted,long rejected,InspectionStatus status) throws SQLException {
        try(var statement=connection.prepareStatement("UPDATE quality_inspections SET accepted_qty=?,rejected_qty=?,status=? WHERE id=?")) {
            statement.setLong(1,accepted);statement.setLong(2,rejected);statement.setString(3,status.name());statement.setLong(4,id);
            if(statement.executeUpdate()!=1)throw missing("Quality inspection");
        }
    }

    public long decision(Connection connection,String key,long inspection,long accepted,long rejected,String reason,long actor) throws SQLException {
        try(var statement=connection.prepareStatement("INSERT INTO quality_decisions(operation_key,inspection_id,accepted_qty,rejected_qty,rejection_reason,actor_user_id) VALUES (?,?,?,?,?,?)")) {
            statement.setString(1,key);statement.setLong(2,inspection);statement.setLong(3,accepted);statement.setLong(4,rejected);
            statement.setString(5,reason);statement.setLong(6,actor);statement.executeUpdate();return lastId(connection);
        } catch(SQLException failure) { throw translate(failure); }
    }

    public long addApproved(Connection connection,long production,long variant,long warehouse,long quantity) throws SQLException {
        try(var statement=connection.prepareStatement("""
                INSERT INTO finished_stock(production_order_id,variant_id,warehouse_id,approved_qty,shipped_qty)
                VALUES (?,?,?,?,0) ON CONFLICT(production_order_id,warehouse_id)
                DO UPDATE SET approved_qty=finished_stock.approved_qty+excluded.approved_qty RETURNING id
                """)) {
            statement.setLong(1,production);statement.setLong(2,variant);statement.setLong(3,warehouse);statement.setLong(4,quantity);
            try(var row=statement.executeQuery()) { row.next();return row.getLong(1); }
        }
    }

    public void approvalMovement(Connection connection,long decision,long stock,long quantity,long actor) throws SQLException {
        try(var statement=connection.prepareStatement("INSERT INTO finished_goods_movements(operation_key,finished_stock_id,kind,quantity,quantity_delta,actor_user_id) VALUES (?,?,'APPROVAL',?,?,?)")) {
            statement.setString(1,"QUALITY:"+decision);statement.setLong(2,stock);statement.setLong(3,quantity);
            statement.setLong(4,quantity);statement.setLong(5,actor);statement.executeUpdate();
        } catch(SQLException failure) { throw translate(failure); }
    }

    public List<QualityDecision> history(Connection connection,long inspection) throws SQLException {
        try(var statement=connection.prepareStatement("SELECT * FROM quality_decisions WHERE inspection_id=? ORDER BY id")) {
            statement.setLong(1,inspection);var result=new ArrayList<QualityDecision>();
            try(var row=statement.executeQuery()) {
                while(row.next())result.add(new QualityDecision(row.getLong("id"),row.getString("operation_key"),inspection,
                        row.getLong("accepted_qty"),row.getLong("rejected_qty"),row.getString("rejection_reason"),
                        row.getLong("actor_user_id"),row.getString("occurred_at")));
            }
            return List.copyOf(result);
        }
    }

    public QualitySummary summary(Connection connection,long production) throws SQLException {
        long sewing;
        try(var statement=connection.prepareStatement("SELECT coalesce(sum(completed_qty),0) FROM sewing_records WHERE production_order_id=?")) {
            statement.setLong(1,production);try(var row=statement.executeQuery()) { row.next();sewing=row.getLong(1); }
        }
        try(var statement=connection.prepareStatement("SELECT coalesce(sum(inspected_qty),0),coalesce(sum(accepted_qty),0),coalesce(sum(rejected_qty),0) FROM quality_inspections WHERE production_order_id=?")) {
            statement.setLong(1,production);try(var row=statement.executeQuery()) { row.next();return new QualitySummary(production,sewing,row.getLong(1),row.getLong(2),row.getLong(3)); }
        }
    }

    public List<FinishedStock> finishedStock(Connection connection,long production) throws SQLException {
        try(var statement=connection.prepareStatement("SELECT * FROM finished_stock WHERE production_order_id=? ORDER BY id")) {
            statement.setLong(1,production);var result=new ArrayList<FinishedStock>();
            try(var row=statement.executeQuery()) {
                while(row.next())result.add(new FinishedStock(row.getLong("id"),production,row.getLong("variant_id"),
                        row.getLong("warehouse_id"),row.getLong("approved_qty"),row.getLong("shipped_qty")));
            }
            return List.copyOf(result);
        }
    }

    private QualityInspection map(ResultSet row) throws SQLException {
        return new QualityInspection(row.getLong("id"),row.getString("inspection_number"),row.getLong("sewing_record_id"),
                row.getLong("production_order_id"),row.getLong("warehouse_id"),row.getLong("inspected_qty"),
                row.getLong("accepted_qty"),row.getLong("rejected_qty"),InspectionStatus.valueOf(row.getString("status")),
                row.getLong("created_by"),row.getString("created_at"));
    }
}
