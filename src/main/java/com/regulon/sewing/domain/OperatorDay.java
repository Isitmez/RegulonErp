package com.regulon.sewing.domain;

import java.time.LocalDate;
import java.util.List;

/** An operator's tally on a day: pieces worked, rejected, earned standard minutes (thousandths), pay and the scans, newest first. */
public record OperatorDay(Operator operator, LocalDate day, long pieces, long rejected, long earnedMilli, long payMinor, List<BundleScan> scans) {
    public OperatorDay { scans = List.copyOf(scans); }

    public static OperatorDay of(Operator operator, LocalDate day, List<BundleScan> scans) {
        long pieces = 0, rejected = 0, earned = 0, pay = 0;
        for (var scan : scans) { pieces += scan.quantity(); rejected += scan.rejected(); earned += scan.earnedMilli(); pay += scan.payMinor(); }
        return new OperatorDay(operator, day, pieces, rejected, earned, pay, scans);
    }
}
