package com.regulon.subcontract.persistence;

import com.regulon.common.infrastructure.database.Sql;
import com.regulon.subcontract.domain.SubcontractCandidate;
import com.regulon.subcontract.domain.SubcontractJob;
import com.regulon.subcontract.domain.SubcontractStatus;
import com.regulon.subcontract.domain.SubcontractView;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;

/** Subcontract (external workshop) jobs, their sewing links, receipts and cost postings. */
public final class SubcontractRepository {

    public long insert(Connection c, String number, long production, long supplier, long quantity, LocalDate due, long cost, long actor) throws SQLException {
        return Sql.insert(c, "INSERT INTO subcontract_jobs(job_number, production_order_id, supplier_id, quantity, due_date, agreed_cost_minor, created_by) VALUES (?, ?, ?, ?, ?, ?, ?)",
                number, production, supplier, quantity, due, cost, actor);
    }

    /** Units of the production already handed to workshops. */
    public long assigned(Connection c, long production) throws SQLException {
        return Sql.number(c, "SELECT coalesce(sum(quantity), 0) FROM subcontract_jobs WHERE production_order_id=?", production);
    }

    public Optional<SubcontractJob> find(Connection c, long id) throws SQLException {
        return Sql.one(c, "SELECT * FROM subcontract_jobs WHERE id=?", SubcontractRepository::map, id);
    }

    public List<SubcontractJob> list(Connection c, int limit, int offset) throws SQLException {
        return Sql.list(c, "SELECT * FROM subcontract_jobs ORDER BY id DESC LIMIT ? OFFSET ?", SubcontractRepository::map, limit, offset);
    }

    /** Jobs with production, order, garment and workshop names: open jobs first (earliest due), then completed ones. */
    public List<SubcontractView> views(Connection c, int limit) throws SQLException {
        return Sql.list(c, """
                SELECT j.*, p.production_number, o.order_number, cu.name AS customer, pr.id AS product_id, pr.code AS product_code, pr.name AS product_name,
                       v.size, v.color, s.name AS supplier, sr.sewing_number,
                       (SELECT count(*) FROM subcontract_receipts x WHERE x.job_id=j.id) AS receipts,
                       EXISTS(SELECT 1 FROM subcontract_cost_postings cp WHERE cp.job_id=j.id) AS cost_posted
                FROM subcontract_jobs j JOIN production_orders p ON p.id=j.production_order_id JOIN order_lines l ON l.id=p.order_line_id
                JOIN customer_orders o ON o.id=l.order_id JOIN customers cu ON cu.id=o.customer_id
                JOIN product_variants v ON v.id=l.variant_id JOIN products pr ON pr.id=v.product_id JOIN suppliers s ON s.id=j.supplier_id
                LEFT JOIN subcontract_sewing_links k ON k.job_id=j.id LEFT JOIN sewing_records sr ON sr.id=k.sewing_record_id
                ORDER BY CASE j.status WHEN 'RECEIVED' THEN 1 ELSE 0 END, j.due_date, j.id DESC LIMIT ?""",
                r -> new SubcontractView(map(r), r.getString("production_number"), r.getString("order_number"), r.getString("customer"),
                        r.getLong("product_id"), r.getString("product_code"), r.getString("product_name"), r.getString("size"), r.getString("color"),
                        r.getString("supplier"), r.getString("sewing_number"), r.getInt("receipts"), r.getInt("cost_posted") == 1), limit);
    }

    /** In-progress sewing of active productions that still has pieces free for a workshop. */
    public List<SubcontractCandidate> candidates(Connection c) throws SQLException {
        return Sql.list(c, """
                SELECT * FROM (
                    SELECT sr.id, sr.sewing_number, p.id AS production_id, p.production_number, o.order_number, cu.name AS customer,
                           pr.id AS product_id, pr.code AS product_code, pr.name AS product_name, v.size, v.color, p.planned_start, p.planned_end,
                           sr.received_qty - sr.completed_qty - sr.rejected_qty AS pending,
                           LEAST(sr.received_qty - sr.completed_qty - sr.rejected_qty
                                 - coalesce((SELECT sum(j.quantity - j.accepted_quantity - j.rejected_quantity) FROM subcontract_jobs j
                                             JOIN subcontract_sewing_links k ON k.job_id=j.id WHERE k.sewing_record_id=sr.id AND j.status IN ('DRAFT', 'SENT')), 0),
                               p.quantity - coalesce((SELECT sum(j.quantity) FROM subcontract_jobs j WHERE j.production_order_id=p.id), 0)) AS available
                    FROM sewing_records sr JOIN production_orders p ON p.id=sr.production_order_id JOIN order_lines l ON l.id=p.order_line_id
                    JOIN customer_orders o ON o.id=l.order_id JOIN customers cu ON cu.id=o.customer_id
                    JOIN product_variants v ON v.id=l.variant_id JOIN products pr ON pr.id=v.product_id
                    WHERE sr.status='IN_PROGRESS' AND p.status IN ('CUTTING', 'SEWING')) candidates
                WHERE available > 0 ORDER BY planned_end, sewing_number""",
                r -> new SubcontractCandidate(r.getLong("id"), r.getString("sewing_number"), r.getLong("production_id"), r.getString("production_number"),
                        r.getString("order_number"), r.getString("customer"), r.getLong("product_id"), r.getString("product_code"), r.getString("product_name"),
                        r.getString("size"), r.getString("color"), r.getLong("pending"), r.getLong("available"),
                        LocalDate.parse(r.getString("planned_start")), LocalDate.parse(r.getString("planned_end"))));
    }

    public void send(Connection c, long id, long actor) throws SQLException {
        if (Sql.update(c, "UPDATE subcontract_jobs SET status='SENT', sent_by=?, sent_at=to_char(clock_timestamp() AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS.MS\"Z\"') WHERE id=? AND status='DRAFT'", actor, id) != 1)
            throw new SQLException("Subcontract send state changed");
    }

    public boolean receiptExists(Connection c, String key) throws SQLException {
        return Sql.exists(c, "SELECT 1 FROM subcontract_receipts WHERE operation_key=?", key);
    }

    /** Records a receipt and advances the job's totals; the job becomes RECEIVED once every unit is accounted for. */
    public void receipt(Connection c, String key, SubcontractJob job, long accepted, long rejected, long actor) throws SQLException {
        Sql.update(c, "INSERT INTO subcontract_receipts(operation_key, job_id, accepted_quantity, rejected_quantity, actor_id) VALUES (?, ?, ?, ?, ?)",
                key, job.id(), accepted, rejected, actor);
        long totalAccepted = job.acceptedQuantity() + accepted, totalRejected = job.rejectedQuantity() + rejected;
        var status = totalAccepted + totalRejected == job.quantity() ? SubcontractStatus.RECEIVED : SubcontractStatus.SENT;
        if (Sql.update(c, "UPDATE subcontract_jobs SET accepted_quantity=?, rejected_quantity=?, status=? WHERE id=? AND status='SENT'",
                totalAccepted, totalRejected, status, job.id()) != 1) throw new SQLException("Subcontract receipt state changed");
    }

    public OptionalLong sewingLink(Connection c, long jobId) throws SQLException {
        return Sql.one(c, "SELECT sewing_record_id FROM subcontract_sewing_links WHERE job_id=?", r -> r.getLong(1), jobId)
                .map(OptionalLong::of).orElse(OptionalLong.empty());
    }

    public void attach(Connection c, SubcontractJob job, long sewing, long actor) throws SQLException {
        Sql.update(c, "INSERT INTO subcontract_sewing_links(job_id, sewing_record_id, baseline_accepted, baseline_rejected, actor_id) VALUES (?, ?, ?, ?, ?)",
                job.id(), sewing, job.acceptedQuantity(), job.rejectedQuantity(), actor);
    }

    /** Outstanding units that other open jobs have claimed on the same sewing record. */
    public long reserved(Connection c, long sewingRecordId, long exceptJob) throws SQLException {
        return Sql.number(c, """
                SELECT coalesce(sum(j.quantity - j.accepted_quantity - j.rejected_quantity), 0)
                FROM subcontract_jobs j JOIN subcontract_sewing_links x ON x.job_id=j.id
                WHERE x.sewing_record_id=? AND j.id<>? AND j.status IN ('DRAFT', 'SENT')""", sewingRecordId, exceptJob);
    }

    public boolean costPosted(Connection c, long job) throws SQLException {
        return Sql.exists(c, "SELECT 1 FROM subcontract_cost_postings WHERE job_id=?", job);
    }

    public void linkCost(Connection c, long job, long cost) throws SQLException {
        Sql.update(c, "INSERT INTO subcontract_cost_postings(job_id, operation_cost_id) VALUES (?, ?)", job, cost);
    }

    private static SubcontractJob map(ResultSet r) throws SQLException {
        return new SubcontractJob(r.getLong("id"), r.getString("job_number"), r.getLong("production_order_id"), r.getLong("supplier_id"), r.getLong("quantity"),
                LocalDate.parse(r.getString("due_date")), r.getLong("agreed_cost_minor"), r.getLong("accepted_quantity"), r.getLong("rejected_quantity"),
                SubcontractStatus.valueOf(r.getString("status")), r.getLong("created_by"), Sql.nullableLong(r, "sent_by"), r.getString("sent_at"));
    }
}
