package com.regulon.scheduling.persistence;

import com.regulon.scheduling.domain.*;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.*;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.*;

public final class SchedulingRepository {

    public record ActiveSubcontractLoad(long jobId, long productionOrderId, long supplierId, String supplierCode, String supplierName, long remainingUnits) { }

    public record ActiveProductionSnapshot(
            long productionOrderId,
            String productionNumber,
            long customerOrderId,
            String customerOrderNumber,
            long quantity,
            LocalDate plannedStart,
            LocalDate plannedEnd,
            String status,
            LocalDate orderDueDate,
            long cutCompleted,
            long sewingCompleted,
            long sewingRejected,
            long qualityDecided) {
    }

    public List<WorkCenterCapacity> listWorkCenters(Connection c) throws SQLException {
        String sql = """
                SELECT stage, daily_capacity_units, work_saturdays, updated_by, updated_at
                FROM work_center_capacities
                ORDER BY CASE stage WHEN 'CUTTING' THEN 1 WHEN 'SEWING' THEN 2 ELSE 3 END
                """;
        List<WorkCenterCapacity> out = new ArrayList<>();
        try (var s = c.prepareStatement(sql); var r = s.executeQuery()) {
            while (r.next()) {
                long updatedByVal = r.getLong(4);
                Long updatedBy = r.wasNull() ? null : updatedByVal;
                out.add(new WorkCenterCapacity(
                        WorkCenterStage.valueOf(r.getString(1)),
                        r.getLong(2),
                        r.getInt(3) == 1,
                        updatedBy,
                        r.getString(5)));
            }
        }
        return List.copyOf(out);
    }

    public WorkCenterCapacity updateWorkCenter(Connection c, WorkCenterStage stage, long dailyCapacityUnits, boolean workSaturdays, long actor) throws SQLException {
        String sql = """
                UPDATE work_center_capacities
                SET daily_capacity_units = ?,
                    work_saturdays = ?,
                    updated_by = ?,
                    updated_at = strftime('%Y-%m-%dT%H:%M:%fZ','now')
                WHERE stage = ?
                """;
        try (var s = c.prepareStatement(sql)) {
            s.setLong(1, dailyCapacityUnits);
            s.setInt(2, workSaturdays ? 1 : 0);
            s.setLong(3, actor);
            s.setString(4, stage.name());
            if (s.executeUpdate() != 1) throw missing("Work center capacity");
        } catch (SQLException e) {
            throw translate(e);
        }
        return listWorkCenters(c).stream().filter(w -> w.stage() == stage).findFirst().orElseThrow(() -> missing("Work center capacity"));
    }

    public List<SupplierCapacity> listSupplierCapacities(Connection c) throws SQLException {
        String sql = """
                SELECT sp.id, sp.code, sp.name,
                       COALESCE(sc.daily_capacity_units, 200) AS daily_cap,
                       COALESCE(sc.lead_buffer_days, 1) AS buffer_days,
                       sc.updated_by,
                       COALESCE(sc.updated_at, '')
                FROM suppliers sp
                LEFT JOIN supplier_capacities sc ON sc.supplier_id = sp.id
                ORDER BY sp.id
                """;
        List<SupplierCapacity> out = new ArrayList<>();
        try (var s = c.prepareStatement(sql); var r = s.executeQuery()) {
            while (r.next()) {
                long updatedByVal = r.getLong(6);
                Long updatedBy = r.wasNull() ? null : updatedByVal;
                out.add(new SupplierCapacity(
                        r.getLong(1),
                        r.getString(2),
                        r.getString(3),
                        r.getLong(4),
                        r.getInt(5),
                        updatedBy,
                        r.getString(7)));
            }
        }
        return List.copyOf(out);
    }

    public boolean supplierExists(Connection c, long supplierId) throws SQLException {
        try (var s = c.prepareStatement("SELECT 1 FROM suppliers WHERE id = ?")) {
            s.setLong(1, supplierId);
            try (var r = s.executeQuery()) { return r.next(); }
        }
    }

    public SupplierCapacity upsertSupplierCapacity(Connection c, long supplierId, long dailyCapacityUnits, int leadBufferDays, long actor) throws SQLException {
        String sql = """
                INSERT INTO supplier_capacities(supplier_id, daily_capacity_units, lead_buffer_days, updated_by, updated_at)
                VALUES (?, ?, ?, ?, strftime('%Y-%m-%dT%H:%M:%fZ','now'))
                ON CONFLICT(supplier_id) DO UPDATE SET
                    daily_capacity_units = excluded.daily_capacity_units,
                    lead_buffer_days = excluded.lead_buffer_days,
                    updated_by = excluded.updated_by,
                    updated_at = excluded.updated_at
                """;
        try (var s = c.prepareStatement(sql)) {
            s.setLong(1, supplierId);
            s.setLong(2, dailyCapacityUnits);
            s.setInt(3, leadBufferDays);
            s.setLong(4, actor);
            s.executeUpdate();
        } catch (SQLException e) {
            throw translate(e);
        }
        return listSupplierCapacities(c).stream()
                .filter(sc -> sc.supplierId() == supplierId)
                .findFirst()
                .orElseThrow(() -> missing("Supplier capacity"));
    }

    public List<ActiveProductionSnapshot> listActiveProductions(Connection c) throws SQLException {
        String sql = """
                SELECT p.id, p.production_number, o.id AS order_id, o.order_number, p.quantity,
                       p.planned_start, p.planned_end, p.status,
                       sch.due_date,
                       COALESCE((SELECT SUM(cr.completed_qty) FROM cutting_records cr WHERE cr.production_order_id = p.id AND cr.status = 'COMPLETED'), 0) AS cut_done,
                       COALESCE((SELECT SUM(sr.completed_qty) FROM sewing_records sr WHERE sr.production_order_id = p.id), 0) AS sew_done,
                       COALESCE((SELECT SUM(sr.rejected_qty) FROM sewing_records sr WHERE sr.production_order_id = p.id), 0) AS sew_rej,
                       COALESCE((SELECT SUM(qi.accepted_qty + qi.rejected_qty) FROM quality_inspections qi WHERE qi.production_order_id = p.id), 0) AS qc_done
                FROM production_orders p
                JOIN order_lines l ON l.id = p.order_line_id
                JOIN customer_orders o ON o.id = l.order_id
                LEFT JOIN order_schedule sch ON sch.order_id = o.id
                WHERE p.status <> 'CANCELLED'
                ORDER BY CASE WHEN sch.due_date IS NULL THEN 1 ELSE 0 END, sch.due_date, p.id
                """;
        List<ActiveProductionSnapshot> out = new ArrayList<>();
        try (var s = c.prepareStatement(sql); var r = s.executeQuery()) {
            while (r.next()) {
                String dueStr = r.getString(9);
                LocalDate dueDate = dueStr == null ? null : LocalDate.parse(dueStr);
                out.add(new ActiveProductionSnapshot(
                        r.getLong(1),
                        r.getString(2),
                        r.getLong(3),
                        r.getString(4),
                        r.getLong(5),
                        LocalDate.parse(r.getString(6)),
                        LocalDate.parse(r.getString(7)),
                        r.getString(8),
                        dueDate,
                        r.getLong(10),
                        r.getLong(11),
                        r.getLong(12),
                        r.getLong(13)));
            }
        }
        return List.copyOf(out);
    }

    public List<ActiveSubcontractLoad> listActiveSubcontractLoads(Connection c) throws SQLException {
        String sql = """
                SELECT j.id, j.production_order_id, j.supplier_id, sp.code, sp.name,
                       j.quantity - COALESCE((SELECT SUM(sr.accepted_quantity + sr.rejected_quantity) FROM subcontract_receipts sr WHERE sr.job_id = j.id), 0) AS rem_qty
                FROM subcontract_jobs j
                JOIN suppliers sp ON sp.id = j.supplier_id
                JOIN production_orders p ON p.id = j.production_order_id
                WHERE p.status <> 'CANCELLED' AND j.status IN ('DRAFT','SENT')
                ORDER BY j.id
                """;
        List<ActiveSubcontractLoad> out = new ArrayList<>();
        try (var s = c.prepareStatement(sql); var r = s.executeQuery()) {
            while (r.next()) {
                long rem = r.getLong(6);
                if (rem > 0) {
                    out.add(new ActiveSubcontractLoad(
                            r.getLong(1), r.getLong(2), r.getLong(3),
                            r.getString(4), r.getString(5), rem));
                }
            }
        }
        return List.copyOf(out);
    }

    public void updatePlannedDates(Connection c, long productionOrderId, LocalDate plannedStart, LocalDate plannedEnd) throws SQLException {
        try (var s = c.prepareStatement("UPDATE production_orders SET planned_start = ?, planned_end = ? WHERE id = ?")) {
            s.setString(1, plannedStart.toString());
            s.setString(2, plannedEnd.toString());
            s.setLong(3, productionOrderId);
            if (s.executeUpdate() != 1) throw missing("Production order");
        } catch (SQLException e) {
            throw translate(e);
        }
    }
}
