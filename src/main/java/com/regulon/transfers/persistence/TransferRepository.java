package com.regulon.transfers.persistence;

import com.regulon.transfers.domain.*;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.*;

/** Caller owns the connection and transaction. */
public final class TransferRepository {
    public long insert(Connection c,String number,long source,long destination,long quantity,long actor) throws SQLException {
        try(var s=c.prepareStatement("INSERT INTO warehouse_transfers(transfer_number,source_lot_id,destination_warehouse_id,quantity,created_by) VALUES(?,?,?,?,?)")) {
            s.setString(1,number);s.setLong(2,source);s.setLong(3,destination);s.setLong(4,quantity);s.setLong(5,actor);
            s.executeUpdate();return lastId(c);
        } catch(SQLException e) {throw translate(e);}
    }
    public Optional<WarehouseTransfer> find(Connection c,long id) throws SQLException {
        try(var s=c.prepareStatement("SELECT * FROM warehouse_transfers WHERE id=?")) {
            s.setLong(1,id);try(var r=s.executeQuery()) {return r.next()?Optional.of(map(r)):Optional.empty();}
        }
    }
    public List<WarehouseTransfer> list(Connection c,int limit,int offset) throws SQLException {
        try(var s=c.prepareStatement("SELECT * FROM warehouse_transfers ORDER BY id DESC LIMIT ? OFFSET ?")) {
            s.setInt(1,limit);s.setInt(2,offset);var result=new ArrayList<WarehouseTransfer>();
            try(var r=s.executeQuery()){while(r.next())result.add(map(r));}return List.copyOf(result);
        }
    }
    public void dispatch(Connection c,long id,long actor) throws SQLException {
        try(var s=c.prepareStatement("UPDATE warehouse_transfers SET status='IN_TRANSIT',dispatched_by=?,dispatched_at=strftime('%Y-%m-%dT%H:%M:%fZ','now') WHERE id=? AND status='DRAFT'")) {
            s.setLong(1,actor);s.setLong(2,id);if(s.executeUpdate()!=1)throw new SQLException("Transfer dispatch state changed");
        }
    }
    public void receive(Connection c,long id,long actor,long lot) throws SQLException {
        try(var s=c.prepareStatement("UPDATE warehouse_transfers SET status='RECEIVED',received_by=?,received_at=strftime('%Y-%m-%dT%H:%M:%fZ','now'),destination_lot_id=? WHERE id=? AND status='IN_TRANSIT'")) {
            s.setLong(1,actor);s.setLong(2,lot);s.setLong(3,id);if(s.executeUpdate()!=1)throw new SQLException("Transfer receipt state changed");
        }
    }
    private static Long nullable(ResultSet r,String column)throws SQLException {long value=r.getLong(column);return r.wasNull()?null:value;}
    private static WarehouseTransfer map(ResultSet r)throws SQLException {
        return new WarehouseTransfer(r.getLong("id"),r.getString("transfer_number"),r.getLong("source_lot_id"),r.getLong("destination_warehouse_id"),
                r.getLong("quantity"),TransferStatus.valueOf(r.getString("status")),nullable(r,"destination_lot_id"),r.getLong("created_by"),
                nullable(r,"dispatched_by"),nullable(r,"received_by"),r.getString("dispatched_at"),r.getString("received_at"));
    }
}
