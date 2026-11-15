package com.regulon.materials.persistence;

import java.sql.Connection;
import java.sql.SQLException;

public final class RequirementsRepository {
    public long available(Connection c,long materialId,long warehouseId) throws SQLException {
        // Java accumulation detects overflow rather than allowing a floating SUM or wraparound.
        try(var s=c.prepareStatement("SELECT physical_qty,reserved_qty FROM stock_lots WHERE material_id=? AND warehouse_id=? ORDER BY id")) {
            s.setLong(1,materialId); s.setLong(2,warehouseId); long total=0;
            try(var r=s.executeQuery()) {
                while(r.next()) total=Math.addExact(total,Math.subtractExact(r.getLong(1),r.getLong(2)));
            }
            return total;
        }
    }
}
