package com.regulon.sewing.persistence;

import com.regulon.common.infrastructure.database.Sql;
import com.regulon.routing.domain.Machine;
import com.regulon.sewing.domain.*;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/** Operators, the piece rate, bundles, bundle scans and completions. SQL only; the caller owns the transaction. */
public final class BundleRepository {
    private static final String BUNDLE = """
            SELECT b.id, b.bundle_code, b.cutting_record_id, cr.cutting_number, b.sequence,
                   (SELECT count(*) FROM cutting_bundles x WHERE x.cutting_record_id=b.cutting_record_id) AS bundles,
                   b.quantity, b.shade, o.order_number, p.production_number, pr.id AS product_id, pr.code AS product_code, pr.name AS product_name,
                   v.size, v.color, (SELECT count(*) FROM product_operations po WHERE po.product_id=pr.id) AS operations,
                   (SELECT count(*) FROM bundle_scans s WHERE s.bundle_id=b.id) AS done,
                   (SELECT coalesce(sum(s.rejected), 0) FROM bundle_scans s WHERE s.bundle_id=b.id) AS rejected,
                   EXISTS (SELECT 1 FROM bundle_completions bc WHERE bc.bundle_id=b.id) AS completed
            FROM cutting_bundles b JOIN cutting_records cr ON cr.id=b.cutting_record_id JOIN production_orders p ON p.id=cr.production_order_id
            JOIN order_lines l ON l.id=p.order_line_id JOIN customer_orders o ON o.id=l.order_id
            JOIN product_variants v ON v.id=l.variant_id JOIN products pr ON pr.id=v.product_id""";
    private static final String SCAN = """
            SELECT s.id, s.bundle_id, b.bundle_code, s.operator_id, op.code AS operator_code, op.name AS operator_name, s.position, s.operation_name,
                   s.machine, s.sam_milli, s.quantity, s.rejected, s.reject_reason, s.pay_minor, s.line_id, s.work_date, s.scanned_at
            FROM bundle_scans s JOIN cutting_bundles b ON b.id=s.bundle_id JOIN operators op ON op.id=s.operator_id""";

    /** A cutting batch as bundling needs it. */
    public record Batch(long id, String cuttingNumber, String status, long completedQuantity, String productionStatus) { }

    // ------------------------------------------------------------------ operators and rate

    public List<Operator> operators(Connection c) throws SQLException {
        return Sql.list(c, "SELECT id, code, name, line_id, active FROM operators ORDER BY active DESC, code", BundleRepository::operator);
    }

    public Optional<Operator> operator(Connection c, long id) throws SQLException {
        return Sql.one(c, "SELECT id, code, name, line_id, active FROM operators WHERE id=?", BundleRepository::operator, id);
    }

    /** Badge codes compare case-insensitively (the column is NOCASE). */
    public Optional<Operator> operatorByCode(Connection c, String code) throws SQLException {
        return Sql.one(c, "SELECT id, code, name, line_id, active FROM operators WHERE code=?", BundleRepository::operator, code);
    }

    public long insertOperator(Connection c, Operator operator) throws SQLException {
        return Sql.insert(c, "INSERT INTO operators(code, name, line_id, active) VALUES (?, ?, ?, ?)",
                operator.code(), operator.name(), operator.lineId(), operator.active());
    }

    public void updateOperator(Connection c, Operator operator) throws SQLException {
        Sql.update(c, "UPDATE operators SET code=?, name=?, line_id=?, active=? WHERE id=?",
                operator.code(), operator.name(), operator.lineId(), operator.active(), operator.id());
    }

    public long minuteRate(Connection c) throws SQLException {
        return Sql.number(c, "SELECT minute_rate_minor FROM piece_rate_settings WHERE id=1");
    }

    public void saveMinuteRate(Connection c, long minor) throws SQLException {
        Sql.update(c, "INSERT INTO piece_rate_settings(id, minute_rate_minor) VALUES (1, ?) ON CONFLICT(id) DO UPDATE SET minute_rate_minor=excluded.minute_rate_minor", minor);
    }

    // ------------------------------------------------------------------ batches and bundles

    public Optional<Batch> batch(Connection c, long cuttingId) throws SQLException {
        return Sql.one(c, "SELECT cr.id, cr.cutting_number, cr.status, cr.completed_qty, p.status FROM cutting_records cr"
                + " JOIN production_orders p ON p.id=cr.production_order_id WHERE cr.id=?",
                r -> new Batch(r.getLong(1), r.getString(2), r.getString(3), r.getLong(4), r.getString(5)), cuttingId);
    }

    /** Completed cutting batches of work orders in cutting or sewing, plus every batch that has bundles; newest first. */
    public List<BundleBatch> batches(Connection c) throws SQLException {
        return Sql.list(c, """
                SELECT cr.id, cr.cutting_number, p.production_number, o.order_number, pr.code, pr.name, v.size, v.color, cr.completed_qty,
                       (SELECT count(*) FROM cutting_bundles b WHERE b.cutting_record_id=cr.id) AS bundles,
                       (SELECT count(*) FROM cutting_bundles b JOIN bundle_completions bc ON bc.bundle_id=b.id WHERE b.cutting_record_id=cr.id) AS finished,
                       EXISTS (SELECT 1 FROM product_operations po WHERE po.product_id=pr.id) AS routing,
                       (SELECT coalesce(sum(sr.received_qty), 0) FROM sewing_records sr WHERE sr.cutting_record_id=cr.id) AS received
                FROM cutting_records cr JOIN production_orders p ON p.id=cr.production_order_id JOIN order_lines l ON l.id=p.order_line_id
                JOIN customer_orders o ON o.id=l.order_id JOIN product_variants v ON v.id=l.variant_id JOIN products pr ON pr.id=v.product_id
                WHERE cr.status='COMPLETED' AND (p.status IN ('CUTTING','SEWING') OR EXISTS (SELECT 1 FROM cutting_bundles b WHERE b.cutting_record_id=cr.id))
                ORDER BY cr.id DESC LIMIT 500""",
                r -> new BundleBatch(r.getLong(1), r.getString(2), r.getString(3), r.getString(4), r.getString(5), r.getString(6), r.getString(7),
                        r.getString(8), r.getLong(9), r.getInt("bundles"), r.getInt("finished"), r.getInt("routing") == 1, r.getLong("received")));
    }

    public boolean bundled(Connection c, long cuttingId) throws SQLException {
        return Sql.exists(c, "SELECT 1 FROM cutting_bundles WHERE cutting_record_id=?", cuttingId);
    }

    /** Whether sewing output was already entered for pieces of this batch. */
    public boolean sewingProgress(Connection c, long cuttingId) throws SQLException {
        return Sql.exists(c, "SELECT 1 FROM sewing_progress sp JOIN sewing_records sr ON sr.id=sp.sewing_record_id WHERE sr.cutting_record_id=?", cuttingId);
    }

    /** Distinct shades of the fabric lots allocated to the batch (materials with a non-fabric category are ignored). */
    public List<String> fabricShades(Connection c, long cuttingId) throws SQLException {
        return Sql.list(c, """
                SELECT DISTINCT s.shade FROM cutting_allocations a JOIN stock_lots l ON l.id=a.lot_id JOIN stock_lot_shades s ON s.lot_id=l.id
                WHERE a.cutting_record_id=?
                  AND NOT EXISTS (SELECT 1 FROM material_specs ms WHERE ms.material_id=l.material_id AND ms.category<>'FABRIC')
                ORDER BY 1""", r -> r.getString(1), cuttingId);
    }

    public long insertBundle(Connection c, String code, long cuttingId, int sequence, long quantity, String shade, long actor) throws SQLException {
        return Sql.insert(c, "INSERT INTO cutting_bundles(bundle_code, cutting_record_id, sequence, quantity, shade, created_by) VALUES (?, ?, ?, ?, ?, ?)",
                code, cuttingId, sequence, quantity, shade, actor);
    }

    public List<CuttingBundle> bundles(Connection c, long cuttingId) throws SQLException {
        return Sql.list(c, BUNDLE + " WHERE b.cutting_record_id=? ORDER BY b.sequence", BundleRepository::bundle, cuttingId);
    }

    public Optional<CuttingBundle> bundle(Connection c, long id) throws SQLException {
        return Sql.one(c, BUNDLE + " WHERE b.id=?", BundleRepository::bundle, id);
    }

    public Optional<CuttingBundle> bundleByCode(Connection c, String code) throws SQLException {
        return Sql.one(c, BUNDLE + " WHERE b.bundle_code=?", BundleRepository::bundle, code);
    }

    // ------------------------------------------------------------------ scans and completions

    public boolean scanExists(Connection c, String key) throws SQLException {
        return Sql.exists(c, "SELECT 1 FROM bundle_scans WHERE operation_key=?", key);
    }

    public long insertScan(Connection c, String key, long bundle, long operator, int position, String name, Machine machine, long samMilli, long quantity,
                           long rejected, String reason, long payMinor, Long line, LocalDate day, long actor) throws SQLException {
        return Sql.insert(c, """
                INSERT INTO bundle_scans(operation_key, bundle_id, operator_id, position, operation_name, machine, sam_milli, quantity, rejected,
                                         reject_reason, pay_minor, line_id, work_date, scanned_by)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                key, bundle, operator, position, name, machine, samMilli, quantity, rejected, reason, payMinor, line, day, actor);
    }

    public Optional<BundleScan> scan(Connection c, long id) throws SQLException {
        return Sql.one(c, SCAN + " WHERE s.id=?", BundleRepository::scan, id);
    }

    public List<BundleScan> scans(Connection c, long bundleId) throws SQLException {
        return Sql.list(c, SCAN + " WHERE s.bundle_id=? ORDER BY s.position", BundleRepository::scan, bundleId);
    }

    /** Scans dated {@code day}, newest first; {@code operatorId} null = all operators. */
    public List<BundleScan> scansOn(Connection c, LocalDate day, Long operatorId) throws SQLException {
        return Sql.list(c, SCAN + " WHERE s.work_date=? AND (? IS NULL OR s.operator_id=?) ORDER BY s.id DESC LIMIT 1000",
                BundleRepository::scan, day, operatorId, operatorId);
    }

    public void deleteScan(Connection c, long id) throws SQLException {
        Sql.update(c, "DELETE FROM bundle_scans WHERE id=?", id);
    }

    public void complete(Connection c, long bundle, long sewingRecord, long progress, long completed, long rejected) throws SQLException {
        Sql.update(c, "INSERT INTO bundle_completions(bundle_id, sewing_record_id, progress_id, completed_qty, rejected_qty) VALUES (?, ?, ?, ?, ?)",
                bundle, sewingRecord, progress, completed, rejected);
    }

    public boolean completed(Connection c, long bundle) throws SQLException {
        return Sql.exists(c, "SELECT 1 FROM bundle_completions WHERE bundle_id=?", bundle);
    }

    // ------------------------------------------------------------------ pay

    public List<Payroll.OperatorPay> payByOperator(Connection c, LocalDate from, LocalDate to) throws SQLException {
        return Sql.list(c, """
                SELECT op.id, op.code, op.name, sl.code, count(*), sum(s.quantity), sum(s.rejected), sum(s.quantity * s.sam_milli), sum(s.pay_minor)
                FROM bundle_scans s JOIN operators op ON op.id=s.operator_id LEFT JOIN sewing_lines sl ON sl.id=op.line_id
                WHERE s.work_date BETWEEN ? AND ? GROUP BY op.id, sl.code ORDER BY op.code""",
                r -> new Payroll.OperatorPay(r.getLong(1), r.getString(2), r.getString(3), r.getString(4), r.getLong(5), r.getLong(6), r.getLong(7),
                        r.getLong(8), r.getLong(9)), from, to);
    }

    public List<Payroll.OperationPay> payByOperation(Connection c, LocalDate from, LocalDate to) throws SQLException {
        return Sql.list(c, """
                SELECT op.id, op.code, op.name, s.operation_name, s.machine, s.sam_milli, count(*), sum(s.quantity), sum(s.quantity * s.sam_milli), sum(s.pay_minor)
                FROM bundle_scans s JOIN operators op ON op.id=s.operator_id
                WHERE s.work_date BETWEEN ? AND ? GROUP BY op.id, s.operation_name, s.machine, s.sam_milli
                ORDER BY op.code, min(s.position), s.operation_name""",
                r -> new Payroll.OperationPay(r.getLong(1), r.getString(2), r.getString(3), r.getString(4), Machine.valueOf(r.getString(5)), r.getLong(6),
                        r.getLong(7), r.getLong(8), r.getLong(9), r.getLong(10)), from, to);
    }

    // ------------------------------------------------------------------ mapping

    private static Operator operator(ResultSet r) throws SQLException {
        return new Operator(r.getLong("id"), r.getString("code"), r.getString("name"), Sql.nullableLong(r, "line_id"), r.getInt("active") == 1);
    }

    private static CuttingBundle bundle(ResultSet r) throws SQLException {
        return new CuttingBundle(r.getLong("id"), r.getString("bundle_code"), r.getLong("cutting_record_id"), r.getString("cutting_number"),
                r.getInt("sequence"), r.getInt("bundles"), r.getLong("quantity"), r.getString("shade"), r.getString("order_number"),
                r.getString("production_number"), r.getLong("product_id"), r.getString("product_code"), r.getString("product_name"),
                r.getString("size"), r.getString("color"), r.getInt("operations"), r.getInt("done"), r.getLong("rejected"), r.getInt("completed") == 1);
    }

    private static BundleScan scan(ResultSet r) throws SQLException {
        return new BundleScan(r.getLong("id"), r.getLong("bundle_id"), r.getString("bundle_code"), r.getLong("operator_id"), r.getString("operator_code"),
                r.getString("operator_name"), r.getInt("position"), r.getString("operation_name"), Machine.valueOf(r.getString("machine")),
                r.getLong("sam_milli"), r.getLong("quantity"), r.getLong("rejected"), r.getString("reject_reason"), r.getLong("pay_minor"),
                Sql.nullableLong(r, "line_id"), LocalDate.parse(r.getString("work_date")), r.getString("scanned_at"));
    }
}
