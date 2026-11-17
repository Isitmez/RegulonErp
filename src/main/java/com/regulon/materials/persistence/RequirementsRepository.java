package com.regulon.materials.persistence;

import com.regulon.common.infrastructure.database.Sql;
import java.sql.Connection;
import java.sql.SQLException;

public final class RequirementsRepository {
    /** Unreserved quantity of a material in a warehouse. */
    public long available(Connection c, long materialId, long warehouseId) throws SQLException {
        // Accumulated in Java with exact arithmetic so an overflow is detected instead of wrapping or using a floating SUM.
        long total = 0;
        for (long free : Sql.list(c, "SELECT physical_qty, reserved_qty FROM stock_lots WHERE material_id=? AND warehouse_id=? ORDER BY id",
                r -> Math.subtractExact(r.getLong(1), r.getLong(2)), materialId, warehouseId)) total = Math.addExact(total, free);
        return total;
    }
}
