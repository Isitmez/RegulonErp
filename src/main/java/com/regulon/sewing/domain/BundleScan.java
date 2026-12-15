package com.regulon.sewing.domain;

import com.regulon.routing.domain.Machine;
import java.time.LocalDate;

/**
 * One routing operation done on a whole bundle by an operator. Name, machine and standard minutes (thousandths) are
 * the routing's values at scan time; {@code payMinor} was fixed then from the minute rate.
 */
public record BundleScan(long id, long bundleId, String bundleCode, long operatorId, String operatorCode, String operatorName, int position,
                         String operationName, Machine machine, long samMilli, long quantity, long rejected, String rejectReason, long payMinor,
                         Long lineId, LocalDate workDate, String scannedAt) {
    /** Earned standard minutes in thousandths: pieces × SAM. */
    public long earnedMilli() { return quantity * samMilli; }
}
