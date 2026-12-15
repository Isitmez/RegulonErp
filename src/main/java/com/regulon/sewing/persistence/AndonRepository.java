package com.regulon.sewing.persistence;

import com.regulon.common.infrastructure.database.Sql;
import com.regulon.sewing.domain.LineAndon;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;

/** Hourly output for the line TV screen. SQL only; the caller owns the transaction. */
public final class AndonRepository {

    /**
     * Completed and rejected pieces of {@code line} with work date {@code day}, per local hour in which the output was
     * entered; only hours with output, earliest first.
     */
    public List<LineAndon.Hour> hours(Connection c, long line, LocalDate day) throws SQLException {
        return Sql.list(c, """
                SELECT CAST(EXTRACT(HOUR FROM CAST(sp.occurred_at AS timestamptz)) AS INTEGER) AS hour, sum(sp.completed_qty), sum(sp.rejected_qty)
                FROM sewing_output_days d JOIN sewing_progress sp ON sp.id=d.progress_id
                WHERE d.work_date=? AND d.line_id=?
                GROUP BY hour ORDER BY hour""",
                r -> new LineAndon.Hour(r.getInt(1), r.getLong(2), r.getLong(3)), day, line);
    }
}
