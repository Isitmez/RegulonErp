package com.regulon.subcontract.persistence;

import com.regulon.common.infrastructure.database.Sql;
import com.regulon.subcontract.domain.SubcontractJob;
import com.regulon.subcontract.domain.SubcontractStatus;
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

    public void send(Connection c, long id, long actor) throws SQLException {
        if (Sql.update(c, "UPDATE subcontract_jobs SET status='SENT', sent_by=?, sent_at=strftime('%Y-%m-%dT%H:%M:%fZ','now') WHERE id=? AND status='DRAFT'", actor, id) != 1)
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
