package com.regulon.costing.persistence;

import com.regulon.costing.domain.*;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.*;

/** SQL mapping only; callers own the shared transaction. */
public final class CostRepository {
    public long orderIdForProduction(Connection c,long productionId) throws SQLException {
        try(var statement=c.prepareStatement("SELECT l.order_id FROM production_orders p JOIN order_lines l ON l.id=p.order_line_id WHERE p.id=?")) {
            statement.setLong(1,productionId);
            try(var row=statement.executeQuery()) {
                if(!row.next()) throw missing("Production order");
                return row.getLong(1);
            }
        }
    }
    public record ProductionInfo(long id,long quantity,String status) { }

    public Optional<ProductionInfo> production(Connection c,long id) throws SQLException {
        try(var s=c.prepareStatement("SELECT quantity,status FROM production_orders WHERE id=?")) {
            s.setLong(1,id);try(var r=s.executeQuery()) {
                return r.next()?Optional.of(new ProductionInfo(id,r.getLong(1),r.getString(2))):Optional.empty();
            }
        }
    }

    public boolean orderExists(Connection c,long id) throws SQLException {
        try(var s=c.prepareStatement("SELECT 1 FROM customer_orders WHERE id=?")) {
            s.setLong(1,id);try(var r=s.executeQuery()) {return r.next();}
        }
    }

    public List<Long> productionsForOrder(Connection c,long id) throws SQLException {
        try(var s=c.prepareStatement("SELECT p.id FROM production_orders p JOIN order_lines l ON l.id=p.order_line_id WHERE l.order_id=? AND p.status<>'CANCELLED' ORDER BY p.id")) {
            s.setLong(1,id);List<Long> result=new ArrayList<>();
            try(var r=s.executeQuery()) {while(r.next())result.add(r.getLong(1));}return List.copyOf(result);
        }
    }

    public Map<Long,Long> snapshot(Connection c,long productionId) throws SQLException {
        try(var s=c.prepareStatement("SELECT material_id,quantity_per_unit FROM production_materials WHERE production_order_id=? ORDER BY material_id")) {
            s.setLong(1,productionId);Map<Long,Long> result=new TreeMap<>();
            try(var r=s.executeQuery()) {while(r.next())result.put(r.getLong(1),r.getLong(2));}return result;
        }
    }

    public long completedCutting(Connection c,long productionId) throws SQLException {
        try(var s=c.prepareStatement("SELECT coalesce(sum(completed_qty),0) FROM cutting_records WHERE production_order_id=? AND status='COMPLETED'")) {
            s.setLong(1,productionId);try(var r=s.executeQuery()) {r.next();return r.getLong(1);}
        }
    }

    public Map<Long,Long> grossConsumption(Connection c,long productionId) throws SQLException {
        try(var s=c.prepareStatement("""
                SELECT l.material_id,x.gross_qty FROM cutting_consumptions x
                JOIN cutting_records c ON c.id=x.cutting_record_id
                JOIN cutting_allocations a ON a.id=x.allocation_id JOIN stock_lots l ON l.id=a.lot_id
                WHERE c.production_order_id=? AND c.status='COMPLETED' ORDER BY l.material_id,x.id
                """)) {
            s.setLong(1,productionId);Map<Long,Long> result=new TreeMap<>();
            try(var r=s.executeQuery()) {while(r.next()) {long quantity=r.getLong(2);if(quantity>0)result.merge(r.getLong(1),quantity,Math::addExact);}}
            return result;
        }
    }

    public CostEstimate insertEstimate(Connection c,String key,long production,long material,long operation,long actor,List<MaterialCostLine> lines) throws SQLException {
        long id;
        try(var s=c.prepareStatement("INSERT INTO cost_estimates(operation_key,production_order_id,material_total_minor,operation_total_minor,created_by) VALUES (?,?,?,?,?)")) {
            s.setString(1,key);s.setLong(2,production);s.setLong(3,material);s.setLong(4,operation);s.setLong(5,actor);s.executeUpdate();id=lastId(c);
        } catch(SQLException failure) {throw translate(failure);}
        try(var s=c.prepareStatement("INSERT INTO cost_estimate_materials(estimate_id,material_id,quantity,unit_cost_minor,total_minor) VALUES (?,?,?,?,?)")) {
            for(var line:lines) {s.setLong(1,id);s.setLong(2,line.materialId());s.setLong(3,line.quantity());s.setLong(4,line.unitCostMinor());s.setLong(5,line.totalMinor());s.addBatch();}s.executeBatch();
        }
        return estimate(c,production).orElseThrow(()->new SQLException("Inserted estimate missing"));
    }

    public Optional<CostEstimate> estimate(Connection c,long production) throws SQLException {
        try(var s=c.prepareStatement("SELECT * FROM cost_estimates WHERE production_order_id=?")) {
            s.setLong(1,production);try(var r=s.executeQuery()) {
                if(!r.next())return Optional.empty();long id=r.getLong("id");
                return Optional.of(new CostEstimate(id,r.getString("operation_key"),production,r.getLong("material_total_minor"),
                        r.getLong("operation_total_minor"),r.getString("currency"),r.getLong("created_by"),r.getString("created_at"),estimateLines(c,id)));
            }
        }
    }

    private List<MaterialCostLine> estimateLines(Connection c,long estimate) throws SQLException {
        try(var s=c.prepareStatement("SELECT material_id,quantity,unit_cost_minor,total_minor FROM cost_estimate_materials WHERE estimate_id=? ORDER BY material_id")) {
            s.setLong(1,estimate);List<MaterialCostLine> lines=new ArrayList<>();
            try(var r=s.executeQuery()) {while(r.next())lines.add(new MaterialCostLine(r.getLong(1),r.getLong(2),r.getLong(3),r.getLong(4)));}return List.copyOf(lines);
        }
    }

    public MaterialCostPosting insertMaterialPosting(Connection c,String key,long production,long total,long actor,List<MaterialCostLine> lines) throws SQLException {
        long id;
        try(var s=c.prepareStatement("INSERT INTO material_cost_postings(operation_key,production_order_id,total_minor,created_by) VALUES (?,?,?,?)")) {
            s.setString(1,key);s.setLong(2,production);s.setLong(3,total);s.setLong(4,actor);s.executeUpdate();id=lastId(c);
        } catch(SQLException failure) {throw translate(failure);}
        try(var s=c.prepareStatement("INSERT INTO material_cost_lines(posting_id,material_id,gross_qty,unit_cost_minor,total_minor) VALUES (?,?,?,?,?)")) {
            for(var line:lines) {s.setLong(1,id);s.setLong(2,line.materialId());s.setLong(3,line.quantity());s.setLong(4,line.unitCostMinor());s.setLong(5,line.totalMinor());s.addBatch();}s.executeBatch();
        }
        return materialPosting(c,production).orElseThrow(()->new SQLException("Inserted material cost missing"));
    }

    public Optional<MaterialCostPosting> materialPosting(Connection c,long production) throws SQLException {
        try(var s=c.prepareStatement("SELECT * FROM material_cost_postings WHERE production_order_id=?")) {
            s.setLong(1,production);try(var r=s.executeQuery()) {
                if(!r.next())return Optional.empty();long id=r.getLong("id");
                return Optional.of(new MaterialCostPosting(id,r.getString("operation_key"),production,r.getLong("total_minor"),
                        r.getString("currency"),r.getLong("created_by"),r.getString("created_at"),materialLines(c,id)));
            }
        }
    }

    private List<MaterialCostLine> materialLines(Connection c,long posting) throws SQLException {
        try(var s=c.prepareStatement("SELECT material_id,gross_qty,unit_cost_minor,total_minor FROM material_cost_lines WHERE posting_id=? ORDER BY material_id")) {
            s.setLong(1,posting);List<MaterialCostLine> lines=new ArrayList<>();
            try(var r=s.executeQuery()) {while(r.next())lines.add(new MaterialCostLine(r.getLong(1),r.getLong(2),r.getLong(3),r.getLong(4)));}return List.copyOf(lines);
        }
    }

    public OperationCost insertOperation(Connection c,String key,long production,String description,long amount,long actor) throws SQLException {
        long id;
        try(var s=c.prepareStatement("INSERT INTO operation_costs(operation_key,production_order_id,description,amount_minor,actor_user_id) VALUES (?,?,?,?,?)")) {
            s.setString(1,key);s.setLong(2,production);s.setString(3,description);s.setLong(4,amount);s.setLong(5,actor);s.executeUpdate();id=lastId(c);
        } catch(SQLException failure) {throw translate(failure);}
        try(var s=c.prepareStatement("SELECT occurred_at FROM operation_costs WHERE id=?")) {
            s.setLong(1,id);try(var r=s.executeQuery()) {r.next();return new OperationCost(id,key,production,description,amount,MinorMoney.CURRENCY,actor,r.getString(1));}
        }
    }

    public List<OperationCost> operations(Connection c,long production) throws SQLException {
        try(var s=c.prepareStatement("SELECT * FROM operation_costs WHERE production_order_id=? ORDER BY id")) {
            s.setLong(1,production);List<OperationCost> result=new ArrayList<>();
            try(var r=s.executeQuery()) {while(r.next())result.add(new OperationCost(r.getLong("id"),r.getString("operation_key"),production,
                    r.getString("description"),r.getLong("amount_minor"),r.getString("currency"),r.getLong("actor_user_id"),r.getString("occurred_at")));}
            return List.copyOf(result);
        }
    }
}
