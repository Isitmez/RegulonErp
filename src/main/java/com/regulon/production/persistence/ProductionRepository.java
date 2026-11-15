package com.regulon.production.persistence;

import com.regulon.materials.domain.BomComponentInput;
import com.regulon.production.domain.*;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.*;

/** Uses the application service's connection; never begins, commits or closes a transaction. */
public final class ProductionRepository {
    public ProductionOrder insert(Connection c,String number,long line,long bom,long quantity,
                                  LocalDate start,LocalDate end,long actor) throws SQLException {
        try(var s=c.prepareStatement("INSERT INTO production_orders(production_number,order_line_id,bom_version_id,quantity,planned_start,planned_end,status,created_by) VALUES (?,?,?,?,?,?,'PLANNED',?)")) {
            s.setString(1,number); s.setLong(2,line); s.setLong(3,bom); s.setLong(4,quantity);
            s.setString(5,start.toString()); s.setString(6,end.toString()); s.setLong(7,actor); s.executeUpdate();
            return find(c,lastId(c)).orElseThrow(() -> new SQLException("Inserted production order missing"));
        } catch(SQLException failure) { throw translate(failure); }
    }

    public void insertSnapshot(Connection c,long production,List<BomComponentInput> components) throws SQLException {
        try(var s=c.prepareStatement("INSERT INTO production_materials(production_order_id,material_id,quantity_per_unit) VALUES (?,?,?)")) {
            for(var component:components) {
                s.setLong(1,production); s.setLong(2,component.materialId()); s.setLong(3,component.quantityPerUnit()); s.addBatch();
            }
            s.executeBatch();
        }
    }

    public Optional<ProductionOrder> find(Connection c,long id) throws SQLException {
        try(var s=c.prepareStatement("SELECT * FROM production_orders WHERE id=?")) {
            s.setLong(1,id); try(var r=s.executeQuery()) { return r.next()?Optional.of(map(r)):Optional.empty(); }
        }
    }

    public List<ProductionOrder> list(Connection c,int limit,int offset) throws SQLException {
        try(var s=c.prepareStatement("SELECT * FROM production_orders ORDER BY id LIMIT ? OFFSET ?")) {
            s.setInt(1,limit); s.setInt(2,offset); var result=new ArrayList<ProductionOrder>();
            try(var r=s.executeQuery()) { while(r.next()) result.add(map(r)); }
            return List.copyOf(result);
        }
    }

    public long plannedForLine(Connection c,long line) throws SQLException {
        try(var s=c.prepareStatement("SELECT coalesce(sum(quantity),0) FROM production_orders WHERE order_line_id=? AND status<>'CANCELLED'")) {
            s.setLong(1,line); try(var r=s.executeQuery()) { r.next(); return r.getLong(1); }
        }
    }

    public List<ProductionMaterial> snapshot(Connection c,long id) throws SQLException {
        try(var s=c.prepareStatement("SELECT material_id,quantity_per_unit FROM production_materials WHERE production_order_id=? ORDER BY material_id")) {
            s.setLong(1,id); var result=new ArrayList<ProductionMaterial>();
            try(var r=s.executeQuery()) { while(r.next()) result.add(new ProductionMaterial(id,r.getLong(1),r.getLong(2))); }
            return List.copyOf(result);
        }
    }

    public void status(Connection c,long id,ProductionStatus state) throws SQLException {
        try(var s=c.prepareStatement("UPDATE production_orders SET status=? WHERE id=?")) {
            s.setString(1,state.name()); s.setLong(2,id); if(s.executeUpdate()!=1) throw missing("Production order");
        }
    }

    public void history(Connection c,long id,ProductionStatus from,ProductionStatus to,long actor) throws SQLException {
        try(var s=c.prepareStatement("INSERT INTO production_history(production_order_id,from_status,to_status,actor_user_id) VALUES (?,?,?,?)")) {
            s.setLong(1,id); s.setString(2,from==null?null:from.name()); s.setString(3,to.name()); s.setLong(4,actor); s.executeUpdate();
        }
    }

    public List<ProductionHistory> history(Connection c,long id) throws SQLException {
        try(var s=c.prepareStatement("SELECT * FROM production_history WHERE production_order_id=? ORDER BY id")) {
            s.setLong(1,id); var result=new ArrayList<ProductionHistory>();
            try(var r=s.executeQuery()) { while(r.next()) {
                String from=r.getString("from_status");
                result.add(new ProductionHistory(r.getLong("id"),id,from==null?null:ProductionStatus.valueOf(from),
                        ProductionStatus.valueOf(r.getString("to_status")),r.getLong("actor_user_id"),r.getString("occurred_at")));
            }}
            return List.copyOf(result);
        }
    }

    public ProductionWip wip(Connection c,ProductionOrder order) throws SQLException {
        long qualityDecided;
        try(var s=c.prepareStatement("SELECT coalesce(sum(accepted_qty+rejected_qty),0) FROM quality_inspections WHERE production_order_id=?")) {
            s.setLong(1,order.id()); try(var r=s.executeQuery()) { r.next(); qualityDecided=r.getLong(1); }
        }
        long cut;
        try(var s=c.prepareStatement("SELECT coalesce(sum(completed_qty),0) FROM cutting_records WHERE production_order_id=? AND status='COMPLETED'")) {
            s.setLong(1,order.id()); try(var r=s.executeQuery()) { r.next(); cut=r.getLong(1); }
        }
        try(var s=c.prepareStatement("SELECT coalesce(sum(received_qty),0),coalesce(sum(completed_qty),0),coalesce(sum(rejected_qty),0) FROM sewing_records WHERE production_order_id=?")) {
            s.setLong(1,order.id()); try(var r=s.executeQuery()) { r.next(); return new ProductionWip(order.quantity(),cut,r.getLong(1),r.getLong(2),r.getLong(3),qualityDecided,order.status()==ProductionStatus.CANCELLED); }
        }
    }

    private ProductionOrder map(ResultSet r) throws SQLException {
        return new ProductionOrder(r.getLong("id"),r.getString("production_number"),r.getLong("order_line_id"),
                r.getLong("bom_version_id"),r.getLong("quantity"),LocalDate.parse(r.getString("planned_start")),
                LocalDate.parse(r.getString("planned_end")),ProductionStatus.valueOf(r.getString("status")),
                r.getLong("created_by"),r.getString("created_at"));
    }
}
