package com.regulon.sewing.persistence;

import com.regulon.common.infrastructure.database.Sql;
import com.regulon.sewing.domain.SewingBoard;
import com.regulon.sewing.domain.SewingLine;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/** Sewing lines, line assignments, output days and the sewing board. SQL only; the caller owns the transaction. */
public final class SewingLineRepository {
    private static final String SAM = "(SELECT CASE WHEN count(*)=0 THEN NULL ELSE sum(po.sam_milli) END FROM product_operations po WHERE po.product_id=v.product_id)";

    public List<SewingLine> lines(Connection c) throws SQLException {
        return Sql.list(c, "SELECT * FROM sewing_lines ORDER BY active DESC, code", SewingLineRepository::line);
    }

    public Optional<SewingLine> line(Connection c, long id) throws SQLException {
        return Sql.one(c, "SELECT * FROM sewing_lines WHERE id=?", SewingLineRepository::line, id);
    }

    public long insert(Connection c, SewingLine line) throws SQLException {
        return Sql.insert(c, "INSERT INTO sewing_lines(code, name, operators, minutes_per_day, active) VALUES (?, ?, ?, ?, ?)",
                line.code(), line.name(), line.operators(), line.minutesPerDay(), line.active());
    }

    public void update(Connection c, SewingLine line) throws SQLException {
        Sql.update(c, "UPDATE sewing_lines SET code=?, name=?, operators=?, minutes_per_day=?, active=? WHERE id=?",
                line.code(), line.name(), line.operators(), line.minutesPerDay(), line.active(), line.id());
    }

    public void assign(Connection c, long record, long line) throws SQLException {
        Sql.update(c, "INSERT INTO sewing_assignments(sewing_record_id, line_id) VALUES (?, ?) ON CONFLICT(sewing_record_id) DO UPDATE SET line_id=excluded.line_id",
                record, line);
    }

    public Optional<Long> lineOf(Connection c, long record) throws SQLException {
        return Sql.one(c, "SELECT line_id FROM sewing_assignments WHERE sewing_record_id=?", r -> r.getLong(1), record);
    }

    public void outputDay(Connection c, long progress, Long line, LocalDate day) throws SQLException {
        Sql.update(c, "INSERT INTO sewing_output_days(progress_id, line_id, work_date) VALUES (?, ?, ?)", progress, line, day);
    }

    /** Open sewing records of active work orders, earliest due date first; {@code reserved} is filled in by the caller. */
    public List<SewingBoard.Work> work(Connection c) throws SQLException {
        return Sql.list(c, "SELECT sr.id, sr.sewing_number, sr.production_order_id, p.production_number, o.order_number, cu.name AS customer,"
                + " pr.code, pr.name, v.size, v.color, sa.line_id, sl.code AS line_code, sr.received_qty, sr.completed_qty, sr.rejected_qty, " + SAM + " AS sam, s.due_date"
                + " FROM sewing_records sr JOIN production_orders p ON p.id=sr.production_order_id JOIN order_lines l ON l.id=p.order_line_id"
                + " JOIN customer_orders o ON o.id=l.order_id JOIN customers cu ON cu.id=o.customer_id JOIN product_variants v ON v.id=l.variant_id"
                + " JOIN products pr ON pr.id=v.product_id LEFT JOIN sewing_assignments sa ON sa.sewing_record_id=sr.id"
                + " LEFT JOIN sewing_lines sl ON sl.id=sa.line_id LEFT JOIN order_schedule s ON s.order_id=o.id"
                + " WHERE sr.status='IN_PROGRESS' AND p.status IN ('CUTTING','SEWING')"
                + " ORDER BY coalesce(s.due_date, '9999-12-31'), sr.id",
                r -> new SewingBoard.Work(r.getLong(1), r.getString(2), r.getLong(3), r.getString(4), r.getString(5), r.getString("customer"),
                        r.getString(7), r.getString(8), r.getString(9), r.getString(10), Sql.nullableLong(r, "line_id"), r.getString("line_code"),
                        r.getLong("received_qty"), r.getLong("completed_qty"), r.getLong("rejected_qty"), 0, Sql.nullableLong(r, "sam"),
                        r.getString("due_date") == null ? null : LocalDate.parse(r.getString("due_date"))));
    }

    /** Completed cutting batches of active work orders with pieces not received into sewing. */
    public List<SewingBoard.Waiting> waiting(Connection c) throws SQLException {
        return Sql.list(c, """
                SELECT * FROM (
                  SELECT cr.id, cr.cutting_number, cr.production_order_id, p.production_number, pr.code, v.size, v.color,
                         cr.completed_qty - coalesce((SELECT sum(x.received_qty) FROM sewing_records x WHERE x.cutting_record_id=cr.id), 0) AS waiting
                  FROM cutting_records cr JOIN production_orders p ON p.id=cr.production_order_id JOIN order_lines l ON l.id=p.order_line_id
                  JOIN product_variants v ON v.id=l.variant_id JOIN products pr ON pr.id=v.product_id
                  WHERE cr.status='COMPLETED' AND p.status IN ('CUTTING','SEWING')
                ) WHERE waiting>0 ORDER BY id""",
                r -> new SewingBoard.Waiting(r.getLong(1), r.getString(2), r.getLong(3), r.getString(4), r.getString(5), r.getString(6), r.getString(7), r.getLong("waiting")));
    }

    /** Per line (null key = unassigned) on a day: {completed, rejected, earned standard minutes in thousandths}. */
    public List<long[]> dayByLine(Connection c, LocalDate day) throws SQLException {
        return Sql.list(c, "SELECT coalesce(d.line_id, 0), sum(sp.completed_qty), sum(sp.rejected_qty), sum(sp.completed_qty * coalesce(" + SAM + ", 0))"
                + " FROM sewing_output_days d JOIN sewing_progress sp ON sp.id=d.progress_id JOIN sewing_records sr ON sr.id=sp.sewing_record_id"
                + " JOIN production_orders p ON p.id=sr.production_order_id JOIN order_lines l ON l.id=p.order_line_id JOIN product_variants v ON v.id=l.variant_id"
                + " WHERE d.work_date=? GROUP BY coalesce(d.line_id, 0)",
                r -> new long[]{r.getLong(1), r.getLong(2), r.getLong(3), r.getLong(4)}, day);
    }

    public List<SewingBoard.DayOutput> days(Connection c, LocalDate from, LocalDate to) throws SQLException {
        return Sql.list(c, """
                SELECT d.work_date, sum(sp.completed_qty), sum(sp.rejected_qty) FROM sewing_output_days d JOIN sewing_progress sp ON sp.id=d.progress_id
                WHERE d.work_date BETWEEN ? AND ? GROUP BY d.work_date ORDER BY d.work_date""",
                r -> new SewingBoard.DayOutput(LocalDate.parse(r.getString(1)), r.getLong(2), r.getLong(3)), from, to);
    }

    private static SewingLine line(ResultSet r) throws SQLException {
        return new SewingLine(r.getLong("id"), r.getString("code"), r.getString("name"), r.getInt("operators"), r.getInt("minutes_per_day"), r.getInt("active") == 1);
    }
}
