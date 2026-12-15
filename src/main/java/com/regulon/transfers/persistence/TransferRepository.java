package com.regulon.transfers.persistence;

import com.regulon.common.infrastructure.database.Sql;
import com.regulon.inventory.domain.MaterialUnit;
import com.regulon.transfers.domain.MovableLot;
import com.regulon.transfers.domain.TransferStatus;
import com.regulon.transfers.domain.TransferView;
import com.regulon.transfers.domain.WarehouseTransfer;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

/** Caller owns the connection and transaction. */
public final class TransferRepository {
    /** Status is derived: a cancellation row overrides the stored status. */
    private static final String SELECT_T = "SELECT t.*, CASE WHEN EXISTS (SELECT 1 FROM transfer_cancellations x WHERE x.transfer_id=t.id) THEN 'CANCELLED' ELSE t.status END AS effective_status FROM warehouse_transfers t";

    public long insert(Connection c, String number, long source, long destination, long quantity, long actor) throws SQLException {
        return Sql.insert(c, "INSERT INTO warehouse_transfers(transfer_number, source_lot_id, destination_warehouse_id, quantity, created_by) VALUES (?, ?, ?, ?, ?)",
                number, source, destination, quantity, actor);
    }

    public Optional<WarehouseTransfer> find(Connection c, long id) throws SQLException {
        return Sql.one(c, SELECT_T + " WHERE t.id=?", TransferRepository::map, id);
    }

    public List<WarehouseTransfer> list(Connection c, int limit, int offset) throws SQLException {
        return Sql.list(c, SELECT_T + " ORDER BY t.id DESC LIMIT ? OFFSET ?", TransferRepository::map, limit, offset);
    }

    /** Every transfer with material, lot and warehouse names: open ones first, newest first within each group. */
    public List<TransferView> views(Connection c, int limit) throws SQLException {
        return Sql.list(c, """
                SELECT t.*, CASE WHEN EXISTS (SELECT 1 FROM transfer_cancellations x WHERE x.transfer_id=t.id) THEN 'CANCELLED' ELSE t.status END AS effective_status, m.code AS material_code, m.name AS material_name, m.unit, l.lot_code, l.roll_code,
                       fw.code || ' · ' || fw.name AS from_warehouse, tw.code || ' · ' || tw.name AS to_warehouse, cu.name AS owner, u.username
                FROM warehouse_transfers t JOIN stock_lots l ON l.id=t.source_lot_id JOIN materials m ON m.id=l.material_id
                JOIN warehouses fw ON fw.id=l.warehouse_id JOIN warehouses tw ON tw.id=t.destination_warehouse_id
                LEFT JOIN warehouse_owners o ON o.warehouse_id=l.warehouse_id LEFT JOIN customers cu ON cu.id=o.customer_id
                JOIN users u ON u.id=t.created_by
                ORDER BY CASE CASE WHEN EXISTS (SELECT 1 FROM transfer_cancellations x WHERE x.transfer_id=t.id) THEN 'CANCELLED' ELSE t.status END WHEN 'IN_TRANSIT' THEN 0 WHEN 'DRAFT' THEN 1 ELSE 2 END, t.id DESC LIMIT ?""",
                r -> new TransferView(map(r), r.getString("material_code"), r.getString("material_name"), MaterialUnit.valueOf(r.getString("unit")),
                        r.getString("lot_code"), r.getString("roll_code"), r.getString("from_warehouse"), r.getString("to_warehouse"),
                        r.getString("owner"), r.getString("username")), limit);
    }

    /** Lots with unreserved stock, by material then warehouse. */
    public List<MovableLot> movableLots(Connection c) throws SQLException {
        return Sql.list(c, """
                SELECT l.id, m.id AS material_id, m.code, m.name, m.unit, l.lot_code, l.roll_code, w.id AS warehouse_id, w.code || ' · ' || w.name AS warehouse,
                       o.customer_id, cu.name AS owner, l.physical_qty - l.reserved_qty AS available
                FROM stock_lots l JOIN materials m ON m.id=l.material_id JOIN warehouses w ON w.id=l.warehouse_id
                LEFT JOIN warehouse_owners o ON o.warehouse_id=l.warehouse_id LEFT JOIN customers cu ON cu.id=o.customer_id
                WHERE l.physical_qty - l.reserved_qty > 0 ORDER BY m.code, w.code, l.lot_code, l.roll_code""",
                r -> new MovableLot(r.getLong("id"), r.getLong("material_id"), r.getString("code"), r.getString("name"), MaterialUnit.valueOf(r.getString("unit")),
                        r.getString("lot_code"), r.getString("roll_code"), r.getLong("warehouse_id"), r.getString("warehouse"),
                        Sql.nullableLong(r, "customer_id"), r.getString("owner"), r.getLong("available")));
    }

    public void dispatch(Connection c, long id, long actor) throws SQLException {
        if (Sql.update(c, "UPDATE warehouse_transfers SET status='IN_TRANSIT', dispatched_by=?, dispatched_at=to_char(clock_timestamp() AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS.MS\"Z\"') WHERE id=? AND status='DRAFT'",
                actor, id) != 1) throw new SQLException("Transfer dispatch state changed");
    }

    public void receive(Connection c, long id, long actor, long lot) throws SQLException {
        if (Sql.update(c, "UPDATE warehouse_transfers SET status='RECEIVED', received_by=?, received_at=to_char(clock_timestamp() AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS.MS\"Z\"'), destination_lot_id=? WHERE id=? AND status='IN_TRANSIT'",
                actor, lot, id) != 1) throw new SQLException("Transfer receipt state changed");
    }

    public void cancel(Connection c, long id, String reason, long actor) throws SQLException {
        Sql.update(c, "INSERT INTO transfer_cancellations(transfer_id, reason, cancelled_by) VALUES (?, ?, ?)", id, reason, actor);
    }

    private static WarehouseTransfer map(ResultSet r) throws SQLException {
        return new WarehouseTransfer(r.getLong("id"), r.getString("transfer_number"), r.getLong("source_lot_id"), r.getLong("destination_warehouse_id"),
                r.getLong("quantity"), TransferStatus.valueOf(r.getString("effective_status")), Sql.nullableLong(r, "destination_lot_id"), r.getLong("created_by"),
                Sql.nullableLong(r, "dispatched_by"), Sql.nullableLong(r, "received_by"), r.getString("dispatched_at"), r.getString("received_at"));
    }
}
