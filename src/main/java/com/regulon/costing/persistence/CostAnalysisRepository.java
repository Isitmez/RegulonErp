package com.regulon.costing.persistence;

import com.regulon.common.infrastructure.database.Sql;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

/** Work orders with what plan-versus-actual costing needs. SQL only; the caller owns the transaction. */
public final class CostAnalysisRepository {

    /** A non-cancelled work order: pieces cut, pieces processed in sewing (finished + rejected) and its order line price. */
    public record ProductionRow(long id, String number, String status, long quantity, long orderId, String orderNumber, long customerId, String customer,
                                long productId, String productCode, String productName, String sku, String size, String colour, long cut, long sewn,
                                Long unitPriceMinor, Long rateMicros) { }

    public List<ProductionRow> productions(Connection c) throws SQLException {
        return Sql.list(c, """
                SELECT p.id, p.production_number, p.status, p.quantity, o.id AS order_id, o.order_number, o.customer_id, cu.name AS customer,
                       v.product_id, pr.code, pr.name, v.sku, v.size, v.color,
                       coalesce((SELECT sum(cr.completed_qty) FROM cutting_records cr WHERE cr.production_order_id=p.id AND cr.status='COMPLETED'), 0) AS cut,
                       coalesce((SELECT sum(sr.completed_qty + sr.rejected_qty) FROM sewing_records sr WHERE sr.production_order_id=p.id), 0) AS sewn,
                       olp.unit_price_minor, olp.rate_micros
                FROM production_orders p JOIN order_lines l ON l.id=p.order_line_id JOIN customer_orders o ON o.id=l.order_id
                JOIN customers cu ON cu.id=o.customer_id JOIN product_variants v ON v.id=l.variant_id JOIN products pr ON pr.id=v.product_id
                LEFT JOIN order_line_prices olp ON olp.order_line_id=l.id
                WHERE p.status<>'CANCELLED' ORDER BY o.id DESC, p.id""",
                r -> new ProductionRow(r.getLong(1), r.getString(2), r.getString(3), r.getLong(4), r.getLong("order_id"), r.getString("order_number"),
                        r.getLong("customer_id"), r.getString("customer"), r.getLong("product_id"), r.getString("code"), r.getString("name"), r.getString("sku"),
                        r.getString("size"), r.getString("color"), r.getLong("cut"), r.getLong("sewn"), Sql.nullableLong(r, "unit_price_minor"),
                        Sql.nullableLong(r, "rate_micros")));
    }

    public String materialCode(Connection c, long material) throws SQLException {
        return Sql.one(c, "SELECT code FROM materials WHERE id=?", r -> r.getString(1), material).orElse("#" + material);
    }
}
