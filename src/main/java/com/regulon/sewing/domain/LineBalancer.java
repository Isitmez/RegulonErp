package com.regulon.sewing.domain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Operator-based line balancing for one style on one sewing line (assembly-line balancing, type 2: the number of
 * operators is fixed, the cycle time is minimised).
 * <ul>
 *   <li>N operators ≤ K operations: the ordered operations are split into N contiguous stations so that the largest
 *       station load is as small as possible (linear partition, dynamic programming, O(K²·N)).</li>
 *   <li>N &gt; K: one station per operation; each extra operator goes to the station with the largest load per operator.</li>
 *   <li>Operators are assigned heaviest station first, picking the operators with the most experience (earned standard
 *       minutes) on the station's machine types; ties go to the higher measured efficiency, then the badge code.</li>
 * </ul>
 * Standard minutes are in thousandths ("milli"), efficiencies in basis points (8000 = 80 %).
 */
public final class LineBalancer {
    private LineBalancer() { }

    /** One routing operation in sewing order. */
    public record Operation(String name, String machine, long samMilli) {
        public Operation {
            Objects.requireNonNull(name); Objects.requireNonNull(machine);
            if (samMilli < 1) throw new IllegalArgumentException("Standard minutes must be positive");
        }
    }

    /**
     * An operator available on the line. {@code experienceMilli} is earned standard minutes per machine type (missing =
     * none); {@code efficiencyBp} is the measured efficiency or null when there is no history.
     */
    public record Operator(long id, String code, String name, Map<String, Long> experienceMilli, Integer efficiencyBp) {
        public Operator { experienceMilli = Map.copyOf(experienceMilli); }
        long experience(Set<String> machines) { return machines.stream().mapToLong(m -> experienceMilli.getOrDefault(m, 0L)).sum(); }
    }

    /** A workstation: its operations, machine types, total load, operators and cycle time per piece (load ÷ operators). */
    public record Station(int number, List<Operation> operations, Set<String> machines, long samMilli, List<Operator> operators) {
        public Station { operations = List.copyOf(operations); machines = Set.copyOf(machines); operators = List.copyOf(operators); }
        public long cycleMilli() { return Math.ceilDiv(samMilli, operators.size()); }
    }

    /**
     * The plan: stations in sewing order, the bottleneck cycle time, expected pieces per hour at {@code efficiencyBp},
     * and the balance efficiency (total SAM ÷ (operators × bottleneck), 10000 = perfectly balanced).
     */
    public record Result(List<Station> stations, long totalSamMilli, long bottleneckMilli, long piecesPerHour, int balanceBp) {
        public Result { stations = List.copyOf(stations); }
        public boolean bottleneck(Station station) { return station.cycleMilli() == bottleneckMilli; }
    }

    public static Result balance(List<Operation> operations, List<Operator> operators, int efficiencyBp) {
        if (operations == null || operations.isEmpty()) throw new IllegalArgumentException("The style has no operations");
        if (operators == null || operators.isEmpty()) throw new IllegalArgumentException("The line has no operators");
        if (efficiencyBp < 1 || efficiencyBp > 15_000) throw new IllegalArgumentException("Efficiency must be 0.01 % to 150 %");
        int k = operations.size(), n = operators.size();
        List<List<Operation>> groups = new ArrayList<>();
        int[] counts;
        if (n <= k) {
            for (int[] range : partition(operations, n)) groups.add(operations.subList(range[0], range[1]));
            counts = new int[groups.size()];
            java.util.Arrays.fill(counts, 1);
        } else {
            for (var operation : operations) groups.add(List.of(operation));
            counts = new int[k];
            java.util.Arrays.fill(counts, 1);
            for (int extra = n - k; extra > 0; extra--) {
                int heaviest = 0;
                for (int i = 1; i < k; i++)   // load_i / count_i > load_h / count_h, compared without division
                    if (operations.get(i).samMilli() * counts[heaviest] > operations.get(heaviest).samMilli() * counts[i]) heaviest = i;
                counts[heaviest]++;
            }
        }
        var loads = groups.stream().mapToLong(g -> g.stream().mapToLong(Operation::samMilli).sum()).toArray();
        var machines = groups.stream().map(g -> (Set<String>) new LinkedHashSet<>(g.stream().map(Operation::machine).toList())).toList();
        // Heaviest station (by cycle time) chooses first among the remaining operators.
        var order = new ArrayList<Integer>();
        for (int i = 0; i < groups.size(); i++) order.add(i);
        final int[] c = counts;
        order.sort(Comparator.comparingLong((Integer i) -> Math.ceilDiv(loads[i], c[i])).reversed().thenComparing(i -> i));
        var remaining = new ArrayList<>(operators);
        var assigned = new ArrayList<List<Operator>>();
        for (int i = 0; i < groups.size(); i++) assigned.add(List.of());
        for (int station : order) {
            var wanted = machines.get(station);
            remaining.sort(Comparator.comparingLong((Operator o) -> o.experience(wanted)).reversed()
                    .thenComparing((Operator o) -> o.efficiencyBp() == null ? -1 : o.efficiencyBp(), Comparator.reverseOrder())
                    .thenComparing(Operator::code));
            assigned.set(station, List.copyOf(remaining.subList(0, counts[station])));
            remaining.subList(0, counts[station]).clear();
        }
        var stations = new ArrayList<Station>();
        for (int i = 0; i < groups.size(); i++) stations.add(new Station(i + 1, groups.get(i), machines.get(i), loads[i], assigned.get(i)));
        long total = operations.stream().mapToLong(Operation::samMilli).sum();
        long bottleneck = stations.stream().mapToLong(Station::cycleMilli).max().orElseThrow();
        long perHour = 60_000L * efficiencyBp / 10_000 / bottleneck;
        int balance = (int) Math.round(total * 10_000.0 / ((double) n * bottleneck));
        return new Result(stations, total, bottleneck, perHour, balance);
    }

    /**
     * Splits the ordered loads into {@code parts} contiguous, non-empty ranges [from, to) minimising the largest range
     * sum; among equal plans the earliest split points win, so the result is deterministic.
     */
    static List<int[]> partition(List<Operation> operations, int parts) {
        int k = operations.size();
        long[] prefix = new long[k + 1];
        for (int i = 0; i < k; i++) prefix[i + 1] = prefix[i] + operations.get(i).samMilli();
        // best[p][i]: smallest possible largest load when the first i operations form p stations
        long[][] best = new long[parts + 1][k + 1];
        int[][] cut = new int[parts + 1][k + 1];
        for (long[] row : best) java.util.Arrays.fill(row, Long.MAX_VALUE);
        best[0][0] = 0;
        for (int p = 1; p <= parts; p++)
            for (int i = p; i <= k - (parts - p); i++)
                for (int j = p - 1; j < i; j++) {
                    if (best[p - 1][j] == Long.MAX_VALUE) continue;
                    long load = Math.max(best[p - 1][j], prefix[i] - prefix[j]);
                    if (load < best[p][i]) { best[p][i] = load; cut[p][i] = j; }
                }
        var ranges = new ArrayList<int[]>();
        for (int p = parts, i = k; p > 0; i = cut[p][i], p--) ranges.addFirst(new int[]{cut[p][i], i});
        return ranges;
    }
}
