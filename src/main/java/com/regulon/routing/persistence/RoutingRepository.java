package com.regulon.routing.persistence;

import com.regulon.common.infrastructure.database.Sql;
import com.regulon.routing.domain.*;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

/** Sewing operation library and product routings. Uses the caller's transaction connection. */
public final class RoutingRepository {
    private static final String OPERATION = "SELECT id, code, name, machine, sam_milli FROM sewing_operations";

    public List<SewingOperation> library(Connection c) throws SQLException {
        return Sql.list(c, OPERATION + " ORDER BY id", RoutingRepository::operation);
    }

    public Optional<SewingOperation> operation(Connection c, long id) throws SQLException {
        return Sql.one(c, OPERATION + " WHERE id=?", RoutingRepository::operation, id);
    }

    public Optional<SewingOperation> operationByCode(Connection c, String code) throws SQLException {
        return Sql.one(c, OPERATION + " WHERE code=?", RoutingRepository::operation, code);
    }

    public SewingOperation insert(Connection c, SewingOperation value) throws SQLException {
        long id = Sql.insert(c, "INSERT INTO sewing_operations(code, name, machine, sam_milli) VALUES (?, ?, ?, ?)",
                value.code(), value.name(), value.machine(), value.samMilli());
        return operation(c, id).orElseThrow();
    }

    public SewingOperation update(Connection c, long id, String name, Machine machine, long samMilli) throws SQLException {
        if (Sql.update(c, "UPDATE sewing_operations SET name=?, machine=?, sam_milli=? WHERE id=?", name, machine, samMilli, id) != 1)
            throw missing("Operation");
        return operation(c, id).orElseThrow();
    }

    private static SewingOperation operation(ResultSet r) throws SQLException {
        return new SewingOperation(r.getLong(1), r.getString(2), r.getString(3), Machine.valueOf(r.getString(4)), r.getLong(5));
    }

    public boolean productExists(Connection c, long productId) throws SQLException {
        return Sql.exists(c, "SELECT 1 FROM products WHERE id=?", productId);
    }

    /** True while a bundle of the product has scans but is not finished: its scans point at routing positions. */
    public boolean openBundleScans(Connection c, long productId) throws SQLException {
        return Sql.exists(c, """
                SELECT 1 FROM bundle_scans s JOIN cutting_bundles b ON b.id=s.bundle_id JOIN cutting_records cr ON cr.id=b.cutting_record_id
                JOIN production_orders p ON p.id=cr.production_order_id JOIN order_lines l ON l.id=p.order_line_id
                JOIN product_variants v ON v.id=l.variant_id
                WHERE v.product_id=? AND NOT EXISTS (SELECT 1 FROM bundle_completions bc WHERE bc.bundle_id=b.id)""", productId);
    }

    public ProductRouting routing(Connection c, long productId) throws SQLException {
        return new ProductRouting(productId, Sql.list(c,
                "SELECT operation_id, name, machine, sam_milli FROM product_operations WHERE product_id=? ORDER BY position",
                r -> new RoutingStep(Sql.nullableLong(r, "operation_id"), r.getString(2), Machine.valueOf(r.getString(3)), r.getLong(4)), productId));
    }

    public void save(Connection c, ProductRouting routing) throws SQLException {
        Sql.update(c, "DELETE FROM product_operations WHERE product_id=?", routing.productId());
        int position = 1;
        for (var step : routing.steps())
            Sql.update(c, "INSERT INTO product_operations(product_id, position, operation_id, name, machine, sam_milli) VALUES (?, ?, ?, ?, ?, ?)",
                    routing.productId(), position++, step.operationId(), step.name(), step.machine(), step.samMilli());
    }

    /** Product id → total SAM (thousandths of a minute) and operation count, for products with a routing. */
    public Map<Long, long[]> totals(Connection c) throws SQLException {
        var result = new LinkedHashMap<Long, long[]>();
        for (var row : Sql.list(c, "SELECT product_id, SUM(sam_milli), COUNT(*) FROM product_operations GROUP BY product_id ORDER BY product_id",
                r -> new long[]{r.getLong(1), r.getLong(2), r.getLong(3)})) result.put(row[0], new long[]{row[1], row[2]});
        return result;
    }
}
