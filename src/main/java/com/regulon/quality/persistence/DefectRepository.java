package com.regulon.quality.persistence;

import com.regulon.common.infrastructure.database.Sql;
import com.regulon.quality.domain.*;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

/** Defect catalogue, defects logged on inspections, AQL audits and quality statistics. Uses the caller's connection. */
public final class DefectRepository {
    private static final String TYPE = "SELECT id, code, name, category, severity, active FROM defect_types";

    // ------------------------------------------------------------------ catalogue

    public List<DefectType> catalogue(Connection c, boolean includeInactive) throws SQLException {
        return Sql.list(c, TYPE + (includeInactive ? "" : " WHERE active=1") + " ORDER BY category, severity, name", DefectRepository::type);
    }

    public Optional<DefectType> type(Connection c, long id) throws SQLException {
        return Sql.one(c, TYPE + " WHERE id=?", DefectRepository::type, id);
    }

    public DefectType insert(Connection c, DefectType value) throws SQLException {
        long id = Sql.insert(c, "INSERT INTO defect_types(code, name, category, severity, active) VALUES (?, ?, ?, ?, ?)",
                value.code(), value.name(), value.category(), value.severity(), value.active());
        return type(c, id).orElseThrow();
    }

    public DefectType update(Connection c, DefectType value) throws SQLException {
        if (Sql.update(c, "UPDATE defect_types SET name=?, category=?, severity=?, active=? WHERE id=?",
                value.name(), value.category(), value.severity(), value.active(), value.id()) != 1) throw missing("Defect type");
        return type(c, value.id()).orElseThrow();
    }

    private static DefectType type(ResultSet r) throws SQLException {
        return new DefectType(r.getLong("id"), r.getString("code"), r.getString("name"), DefectCategory.valueOf(r.getString("category")),
                Severity.valueOf(r.getString("severity")), r.getInt("active") == 1);
    }

    // ------------------------------------------------------------------ defects and audits on inspections

    /** Adds to the counts already logged on the inspection. */
    public void addDefects(Connection c, long inspectionId, Map<Long, Long> defects) throws SQLException {
        for (var entry : defects.entrySet())
            Sql.update(c, """
                    INSERT INTO inspection_defects(inspection_id, defect_type_id, quantity) VALUES (?, ?, ?)
                    ON CONFLICT(inspection_id, defect_type_id) DO UPDATE SET quantity=inspection_defects.quantity+excluded.quantity""",
                    inspectionId, entry.getKey(), entry.getValue());
    }

    public List<DefectCount> defects(Connection c, long inspectionId) throws SQLException {
        return Sql.list(c, """
                SELECT t.id, t.code, t.name, t.category, t.severity, t.active, d.quantity FROM inspection_defects d
                JOIN defect_types t ON t.id=d.defect_type_id WHERE d.inspection_id=? ORDER BY d.quantity DESC, t.name""",
                r -> new DefectCount(type(r), r.getLong("quantity")), inspectionId);
    }

    public void saveAudit(Connection c, long inspectionId, int sample, AqlLevel major, AqlLevel minor, long critical, long majorFound, long minorFound,
                          Verdict verdict, long actor) throws SQLException {
        Sql.update(c, """
                INSERT INTO inspection_audits(inspection_id, sample_size, major_aql, minor_aql, critical_found, major_found, minor_found, verdict, audited_by)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT(inspection_id) DO UPDATE SET sample_size=excluded.sample_size, major_aql=excluded.major_aql, minor_aql=excluded.minor_aql,
                    critical_found=excluded.critical_found, major_found=excluded.major_found, minor_found=excluded.minor_found, verdict=excluded.verdict,
                    audited_by=excluded.audited_by, audited_at=to_char(clock_timestamp() AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.MS"Z"')""",
                inspectionId, sample, major.label(), minor.label(), critical, majorFound, minorFound, verdict, actor);
    }

    public Optional<InspectionAudit> audit(Connection c, long inspectionId) throws SQLException {
        return Sql.one(c, "SELECT * FROM inspection_audits WHERE inspection_id=?", DefectRepository::audit, inspectionId);
    }

    private static InspectionAudit audit(ResultSet r) throws SQLException {
        return new InspectionAudit(r.getLong("inspection_id"), r.getInt("sample_size"), AqlLevel.of(r.getString("major_aql")), AqlLevel.of(r.getString("minor_aql")),
                r.getLong("critical_found"), r.getLong("major_found"), r.getLong("minor_found"), Verdict.valueOf(r.getString("verdict")), r.getString("audited_at"));
    }

    // ------------------------------------------------------------------ open work

    public List<QualityWork.ToInspect> toInspect(Connection c) throws SQLException {
        return Sql.list(c, """
                SELECT s.id, s.sewing_number, p.id AS production_id, p.production_number, pr.id AS product_id, pr.code, pr.name, v.sku, v.size, v.color,
                       s.completed_qty - coalesce((SELECT sum(q.inspected_qty) FROM quality_inspections q WHERE q.sewing_record_id=s.id), 0) AS pieces
                FROM sewing_records s JOIN production_orders p ON p.id=s.production_order_id JOIN order_lines l ON l.id=p.order_line_id
                JOIN product_variants v ON v.id=l.variant_id JOIN products pr ON pr.id=v.product_id
                WHERE p.status='QUALITY_CONTROL'
                  AND s.completed_qty - coalesce((SELECT sum(q.inspected_qty) FROM quality_inspections q WHERE q.sewing_record_id=s.id), 0) > 0
                ORDER BY p.planned_end, s.id LIMIT 500""",
                r -> new QualityWork.ToInspect(r.getLong(1), r.getString(2), r.getLong(3), r.getString(4), r.getLong(5), r.getString(6), r.getString(7),
                        r.getString(8), r.getString(9), r.getString(10), r.getLong("pieces")));
    }

    public List<QualityWork.OpenInspection> openInspections(Connection c) throws SQLException {
        return Sql.list(c, """
                SELECT q.*, p.production_number, pr.id AS product_id, pr.code AS product_code, pr.name AS product_name, v.sku, v.size, v.color
                FROM quality_inspections q JOIN production_orders p ON p.id=q.production_order_id JOIN order_lines l ON l.id=p.order_line_id
                JOIN product_variants v ON v.id=l.variant_id JOIN products pr ON pr.id=v.product_id
                WHERE q.status='PENDING' ORDER BY q.id LIMIT 500""",
                r -> new QualityWork.OpenInspection(QualityRepository.map(r), r.getString("production_number"), r.getLong("product_id"), r.getString("product_code"),
                        r.getString("product_name"), r.getString("sku"), r.getString("size"), r.getString("color")));
    }

    // ------------------------------------------------------------------ statistics

    public long[] totals(Connection c, LocalDate from, LocalDate to) throws SQLException {
        return Sql.one(c, """
                SELECT count(*), coalesce(sum(inspected_qty),0), coalesce(sum(accepted_qty),0), coalesce(sum(rejected_qty),0)
                FROM quality_inspections WHERE substr(created_at,1,10) BETWEEN ? AND ?""",
                r -> new long[]{r.getLong(1), r.getLong(2), r.getLong(3), r.getLong(4)}, from, to).orElseThrow();
    }

    public long[] auditVerdicts(Connection c, LocalDate from, LocalDate to) throws SQLException {
        return Sql.one(c, """
                SELECT count(*) FILTER (WHERE a.verdict='PASS'), count(*) FILTER (WHERE a.verdict='FAIL') FROM inspection_audits a
                JOIN quality_inspections q ON q.id=a.inspection_id WHERE substr(q.created_at,1,10) BETWEEN ? AND ?""",
                r -> new long[]{r.getLong(1), r.getLong(2)}, from, to).orElseThrow();
    }

    public List<DefectCount> pareto(Connection c, LocalDate from, LocalDate to) throws SQLException {
        return Sql.list(c, """
                SELECT t.id, t.code, t.name, t.category, t.severity, t.active, sum(d.quantity) AS quantity FROM inspection_defects d
                JOIN defect_types t ON t.id=d.defect_type_id JOIN quality_inspections q ON q.id=d.inspection_id
                WHERE substr(q.created_at,1,10) BETWEEN ? AND ? GROUP BY t.id ORDER BY quantity DESC, t.name""",
                r -> new DefectCount(type(r), r.getLong("quantity")), from, to);
    }

    public Map<DefectCategory, Long> byCategory(List<DefectCount> pareto) {
        var result = new EnumMap<DefectCategory, Long>(DefectCategory.class);
        for (var count : pareto) result.merge(count.type().category(), count.quantity(), Long::sum);
        return result;
    }

    public List<QualityStats.ProductQuality> products(Connection c, LocalDate from, LocalDate to) throws SQLException {
        return Sql.list(c, """
                SELECT pr.id, pr.code, pr.name, sum(q.inspected_qty), sum(q.rejected_qty),
                       coalesce(sum((SELECT sum(d.quantity) FROM inspection_defects d WHERE d.inspection_id=q.id)),0)
                FROM quality_inspections q JOIN production_orders p ON p.id=q.production_order_id JOIN order_lines l ON l.id=p.order_line_id
                JOIN product_variants v ON v.id=l.variant_id JOIN products pr ON pr.id=v.product_id
                WHERE substr(q.created_at,1,10) BETWEEN ? AND ? GROUP BY pr.id ORDER BY 6 DESC, 2""",
                r -> new QualityStats.ProductQuality(r.getLong(1), r.getString(2), r.getString(3), r.getLong(4), r.getLong(5), r.getLong(6)), from, to);
    }

    public List<QualityStats.RecentInspection> recent(Connection c, LocalDate from, LocalDate to, int limit) throws SQLException {
        var rows = Sql.list(c, """
                SELECT q.*, p.production_number, pr.id AS product_id, pr.code AS product_code, pr.name AS product_name, v.sku,
                       coalesce((SELECT sum(d.quantity) FROM inspection_defects d WHERE d.inspection_id=q.id),0) AS defects
                FROM quality_inspections q JOIN production_orders p ON p.id=q.production_order_id JOIN order_lines l ON l.id=p.order_line_id
                JOIN product_variants v ON v.id=l.variant_id JOIN products pr ON pr.id=v.product_id
                WHERE substr(q.created_at,1,10) BETWEEN ? AND ? ORDER BY q.id DESC LIMIT ?""",
                r -> new QualityStats.RecentInspection(QualityRepository.map(r), r.getString("production_number"), r.getLong("product_id"),
                        r.getString("product_code"), r.getString("product_name"), r.getString("sku"), null, r.getLong("defects")), from, to, limit);
        var result = new java.util.ArrayList<QualityStats.RecentInspection>();
        for (var row : rows) result.add(new QualityStats.RecentInspection(row.inspection(), row.productionNumber(), row.productId(), row.productCode(),
                row.productName(), row.sku(), audit(c, row.inspection().id()).orElse(null), row.defects()));
        return result;
    }
}
