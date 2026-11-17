package com.regulon.transfers.persistence;

import com.regulon.common.infrastructure.database.Sql;
import com.regulon.transfers.domain.TransferStatus;
import com.regulon.transfers.domain.WarehouseTransfer;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

/** Caller owns the connection and transaction. */
public final class TransferRepository {

    public long insert(Connection c, String number, long source, long destination, long quantity, long actor) throws SQLException {
        return Sql.insert(c, "INSERT INTO warehouse_transfers(transfer_number, source_lot_id, destination_warehouse_id, quantity, created_by) VALUES (?, ?, ?, ?, ?)",
                number, source, destination, quantity, actor);
    }

    public Optional<WarehouseTransfer> find(Connection c, long id) throws SQLException {
        return Sql.one(c, "SELECT * FROM warehouse_transfers WHERE id=?", TransferRepository::map, id);
    }

    public List<WarehouseTransfer> list(Connection c, int limit, int offset) throws SQLException {
        return Sql.list(c, "SELECT * FROM warehouse_transfers ORDER BY id DESC LIMIT ? OFFSET ?", TransferRepository::map, limit, offset);
    }

    public void dispatch(Connection c, long id, long actor) throws SQLException {
        if (Sql.update(c, "UPDATE warehouse_transfers SET status='IN_TRANSIT', dispatched_by=?, dispatched_at=strftime('%Y-%m-%dT%H:%M:%fZ','now') WHERE id=? AND status='DRAFT'",
                actor, id) != 1) throw new SQLException("Transfer dispatch state changed");
    }

    public void receive(Connection c, long id, long actor, long lot) throws SQLException {
        if (Sql.update(c, "UPDATE warehouse_transfers SET status='RECEIVED', received_by=?, received_at=strftime('%Y-%m-%dT%H:%M:%fZ','now'), destination_lot_id=? WHERE id=? AND status='IN_TRANSIT'",
                actor, lot, id) != 1) throw new SQLException("Transfer receipt state changed");
    }

    private static WarehouseTransfer map(ResultSet r) throws SQLException {
        return new WarehouseTransfer(r.getLong("id"), r.getString("transfer_number"), r.getLong("source_lot_id"), r.getLong("destination_warehouse_id"),
                r.getLong("quantity"), TransferStatus.valueOf(r.getString("status")), Sql.nullableLong(r, "destination_lot_id"), r.getLong("created_by"),
                Sql.nullableLong(r, "dispatched_by"), Sql.nullableLong(r, "received_by"), r.getString("dispatched_at"), r.getString("received_at"));
    }
}
