package com.regulon.sewing.persistence;

import com.regulon.sewing.domain.*;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.*;

/** JDBC mapping only; the application owns the shared transaction connection. */
public final class SewingRepository {
    public record CuttingSource(long id, long productionOrderId, long completedQuantity, String status) { }

    public Optional<CuttingSource> cutting(Connection c, long id) throws SQLException {
        try (var s = c.prepareStatement("SELECT id,production_order_id,completed_qty,status FROM cutting_records WHERE id=?")) {
            s.setLong(1,id);
            try (var r=s.executeQuery()) {
                return r.next() ? Optional.of(new CuttingSource(r.getLong(1),r.getLong(2),r.getLong(3),r.getString(4))) : Optional.empty();
            }
        }
    }

    public long transferredFromCutting(Connection c, long cuttingId) throws SQLException {
        try (var s=c.prepareStatement("SELECT coalesce(sum(received_qty),0) FROM sewing_records WHERE cutting_record_id=?")) {
            s.setLong(1,cuttingId);
            try (var r=s.executeQuery()) { r.next(); return r.getLong(1); }
        }
    }

    public SewingRecord insert(Connection c,String number,long production,long cutting,long received,long actor) throws SQLException {
        try (var s=c.prepareStatement("INSERT INTO sewing_records(sewing_number,production_order_id,cutting_record_id,received_qty,completed_qty,rejected_qty,status,created_by) VALUES (?,?,?,?,0,0,'IN_PROGRESS',?)")) {
            s.setString(1,number);s.setLong(2,production);s.setLong(3,cutting);s.setLong(4,received);s.setLong(5,actor);
            s.executeUpdate(); return find(c,lastId(c)).orElseThrow(()->new SQLException("Inserted sewing record missing"));
        } catch (SQLException e) { throw translate(e); }
    }

    public Optional<SewingRecord> find(Connection c,long id) throws SQLException {
        try (var s=c.prepareStatement("SELECT * FROM sewing_records WHERE id=?")) {
            s.setLong(1,id);
            try(var r=s.executeQuery()) { return r.next()?Optional.of(map(r)):Optional.empty(); }
        }
    }

    public List<SewingRecord> list(Connection c,long production,int limit,int offset) throws SQLException {
        try(var s=c.prepareStatement("SELECT * FROM sewing_records WHERE production_order_id=? ORDER BY id LIMIT ? OFFSET ?")) {
            s.setLong(1,production);s.setInt(2,limit);s.setInt(3,offset);
            List<SewingRecord> result=new ArrayList<>();
            try(var r=s.executeQuery()) { while(r.next())result.add(map(r)); }
            return List.copyOf(result);
        }
    }

    public boolean operationExists(Connection c,String key) throws SQLException {
        try(var s=c.prepareStatement("SELECT 1 FROM sewing_progress WHERE operation_key=?")) {
            s.setString(1,key);try(var r=s.executeQuery()) { return r.next(); }
        }
    }

    public void updateProgress(Connection c,long id,long completed,long rejected,SewingStatus status) throws SQLException {
        try(var s=c.prepareStatement("UPDATE sewing_records SET completed_qty=?,rejected_qty=?,status=? WHERE id=?")) {
            s.setLong(1,completed);s.setLong(2,rejected);s.setString(3,status.name());s.setLong(4,id);
            if(s.executeUpdate()!=1)throw missing("Sewing record");
        }
    }

    public void progress(Connection c,String key,long record,long completed,long rejected,String reason,long actor) throws SQLException {
        try(var s=c.prepareStatement("INSERT INTO sewing_progress(operation_key,sewing_record_id,completed_qty,rejected_qty,rejection_reason,actor_user_id) VALUES (?,?,?,?,?,?)")) {
            s.setString(1,key);s.setLong(2,record);s.setLong(3,completed);s.setLong(4,rejected);s.setString(5,reason);s.setLong(6,actor);s.executeUpdate();
        } catch(SQLException e) { throw translate(e); }
    }

    public long processedForProduction(Connection c,long production) throws SQLException {
        try(var s=c.prepareStatement("SELECT coalesce(sum(completed_qty+rejected_qty),0) FROM sewing_records WHERE production_order_id=?")) {
            s.setLong(1,production);try(var r=s.executeQuery()) { r.next();return r.getLong(1); }
        }
    }

    public long completedCuttingForProduction(Connection c,long production) throws SQLException {
        try(var s=c.prepareStatement("SELECT coalesce(sum(completed_qty),0) FROM cutting_records WHERE production_order_id=? AND status='COMPLETED'")) {
            s.setLong(1,production);try(var r=s.executeQuery()) { r.next();return r.getLong(1); }
        }
    }

    public List<SewingProgress> history(Connection c,long record) throws SQLException {
        try(var s=c.prepareStatement("SELECT * FROM sewing_progress WHERE sewing_record_id=? ORDER BY id")) {
            s.setLong(1,record);List<SewingProgress> result=new ArrayList<>();
            try(var r=s.executeQuery()) { while(r.next())result.add(new SewingProgress(r.getLong("id"),r.getString("operation_key"),record,
                    r.getLong("completed_qty"),r.getLong("rejected_qty"),r.getString("rejection_reason"),r.getLong("actor_user_id"),r.getString("occurred_at"))); }
            return List.copyOf(result);
        }
    }

    private SewingRecord map(ResultSet r) throws SQLException {
        return new SewingRecord(r.getLong("id"),r.getString("sewing_number"),r.getLong("production_order_id"),r.getLong("cutting_record_id"),
                r.getLong("received_qty"),r.getLong("completed_qty"),r.getLong("rejected_qty"),SewingStatus.valueOf(r.getString("status")),
                r.getLong("created_by"),r.getString("created_at"));
    }
}
