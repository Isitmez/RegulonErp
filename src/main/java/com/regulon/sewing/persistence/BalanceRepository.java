package com.regulon.sewing.persistence;

import com.regulon.common.infrastructure.database.Sql;
import com.regulon.sewing.domain.LineBalance;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Read-only inputs of line balancing; the application owns the supplied transaction. */
public final class BalanceRepository {

    public record LineOperator(long id, String code, String name) { }

    public List<LineOperator> operators(Connection c, long lineId) throws SQLException {
        return Sql.list(c, "SELECT id, code, name FROM operators WHERE line_id=? AND active=1 ORDER BY code",
                r -> new LineOperator(r.getLong(1), r.getString(2), r.getString(3)), lineId);
    }

    /** Styles with a routing, the ones with most open sewing pieces on the line first. */
    public List<LineBalance.Style> styles(Connection c, long lineId) throws SQLException {
        return Sql.list(c, """
                SELECT pr.id, pr.code, pr.name, (SELECT sum(po.sam_milli) FROM product_operations po WHERE po.product_id=pr.id) AS sam,
                       coalesce((SELECT sum(sr.received_qty - sr.completed_qty - sr.rejected_qty)
                                 FROM sewing_records sr JOIN sewing_assignments sa ON sa.sewing_record_id=sr.id
                                 JOIN production_orders p ON p.id=sr.production_order_id JOIN order_lines l ON l.id=p.order_line_id
                                 JOIN product_variants v ON v.id=l.variant_id
                                 WHERE sa.line_id=? AND sr.status='IN_PROGRESS' AND v.product_id=pr.id), 0) AS wip
                FROM products pr WHERE EXISTS (SELECT 1 FROM product_operations po WHERE po.product_id=pr.id)
                ORDER BY wip DESC, pr.code""",
                r -> new LineBalance.Style(r.getLong(1), r.getString(2), r.getString(3), r.getLong("sam"), r.getLong("wip")), lineId);
    }

    /** Earned standard minutes (milli) per operator and machine type since {@code from}. */
    public Map<Long, Map<String, Long>> experience(Connection c, LocalDate from) throws SQLException {
        var result = new HashMap<Long, Map<String, Long>>();
        for (var row : Sql.list(c, "SELECT operator_id, machine, sum(sam_milli*quantity) FROM bundle_scans WHERE work_date>=? GROUP BY operator_id, machine",
                r -> new Object[]{r.getLong(1), r.getString(2), r.getLong(3)}, from.toString()))
            result.computeIfAbsent((Long) row[0], k -> new HashMap<>()).put((String) row[1], (Long) row[2]);
        return result;
    }

    /** Per operator: earned standard minutes (milli) and the number of days over their last {@code days} days with scans. */
    public Map<Long, long[]> recentOutput(Connection c, int days) throws SQLException {
        var result = new HashMap<Long, long[]>();
        for (var row : Sql.list(c, """
                SELECT operator_id, sum(earned), count(*) FROM (
                    SELECT operator_id, work_date, sum(sam_milli*quantity) AS earned,
                           dense_rank() OVER (PARTITION BY operator_id ORDER BY work_date DESC) AS rank
                    FROM bundle_scans GROUP BY operator_id, work_date)
                WHERE rank<=? GROUP BY operator_id""", r -> new long[]{r.getLong(1), r.getLong(2), r.getLong(3)}, days))
            result.put(row[0], new long[]{row[1], row[2]});
        return result;
    }
}
