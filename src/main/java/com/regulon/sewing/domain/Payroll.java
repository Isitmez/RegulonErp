package com.regulon.sewing.domain;

import com.regulon.routing.domain.Machine;
import java.time.LocalDate;
import java.util.List;

/**
 * Piece-rate pay for scans dated {@code from}–{@code to}: per operator and per operator × operation. Pay is the sum of
 * the amounts fixed at each scan; earned minutes are in thousandths. {@code minuteRateMinor} is today's rate.
 */
public record Payroll(LocalDate from, LocalDate to, long minuteRateMinor, List<OperatorPay> operators, List<OperationPay> details) {
    public Payroll { operators = List.copyOf(operators); details = List.copyOf(details); }

    public record OperatorPay(long operatorId, String code, String name, String lineCode, long scans, long pieces, long rejected,
                              long earnedMilli, long payMinor) { }

    public record OperationPay(long operatorId, String operatorCode, String operatorName, String operationName, Machine machine, long samMilli,
                               long scans, long pieces, long earnedMilli, long payMinor) { }

    public long pieces() { return operators.stream().mapToLong(OperatorPay::pieces).sum(); }
    public long earnedMilli() { return operators.stream().mapToLong(OperatorPay::earnedMilli).sum(); }
    public long payMinor() { return operators.stream().mapToLong(OperatorPay::payMinor).sum(); }
}
