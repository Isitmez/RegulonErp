package com.regulon.sewing;

import com.regulon.sewing.domain.LineBalancer;
import com.regulon.sewing.domain.LineBalancer.Operation;
import com.regulon.sewing.domain.LineBalancer.Operator;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/** The balancing algorithm alone: station split, extra operators, operator choice and the resulting figures. */
class LineBalancerTest {
    private static Operation op(String name, String machine, long sam) { return new Operation(name, machine, sam); }

    private static Operator operator(String code, Map<String, Long> experience, Integer efficiency) {
        return new Operator(code.hashCode(), code, code, experience, efficiency);
    }

    private static List<Operator> operators(int n) {
        var list = new ArrayList<Operator>();
        for (int i = 1; i <= n; i++) list.add(operator(String.format("OP-%02d", i), Map.of(), null));
        return list;
    }

    @Test
    void fewerOperatorsThanOperationsShareContiguousStationsWithTheSmallestBottleneck() {
        var ops = List.of(op("A", "OVERLOCK", 400), op("B", "OVERLOCK", 300), op("C", "LOCKSTITCH", 500),
                op("D", "COVERSTITCH", 200), op("E", "IRON", 600));
        var result = LineBalancer.balance(ops, operators(3), 8_000);
        assertEquals(3, result.stations().size());
        assertEquals(700, result.bottleneckMilli(), "A+B | C+D | E = 700, 700, 600 is the best split");
        assertEquals(2_000, result.totalSamMilli());
        assertEquals(List.of("A", "B"), result.stations().getFirst().operations().stream().map(Operation::name).toList());
        assertEquals(68, result.piecesPerHour(), "60 min ÷ 0.7 min × 80 %");
        assertEquals(9_524, result.balanceBp(), "2.0 min ÷ (3 × 0.7 min)");
        assertTrue(result.stations().stream().allMatch(s -> s.operators().size() == 1));
    }

    @Test
    void partitionMatchesBruteForceOnRandomRoutings() {
        var random = new Random(7);
        for (int run = 0; run < 200; run++) {
            int k = 2 + random.nextInt(8), n = 1 + random.nextInt(k);
            var ops = new ArrayList<Operation>();
            for (int i = 0; i < k; i++) ops.add(op("O" + i, "M", 100 + random.nextInt(900)));
            long expected = bruteForce(ops.stream().mapToLong(Operation::samMilli).toArray(), n);
            assertEquals(expected, LineBalancer.balance(ops, operators(n), 10_000).bottleneckMilli(), "run " + run);
        }
    }

    /** Smallest possible largest station load over every way to cut {@code loads} into {@code parts} contiguous pieces. */
    private static long bruteForce(long[] loads, int parts) {
        long best = Long.MAX_VALUE;
        int k = loads.length;
        for (int mask = 0; mask < (1 << (k - 1)); mask++) {
            if (Integer.bitCount(mask) != parts - 1) continue;
            long max = 0, sum = 0;
            for (int i = 0; i < k; i++) {
                sum += loads[i];
                if (i == k - 1 || (mask & (1 << i)) != 0) { max = Math.max(max, sum); sum = 0; }
            }
            best = Math.min(best, max);
        }
        return best;
    }

    @Test
    void extraOperatorsGoToTheSlowestOperations() {
        var ops = List.of(op("Shoulders", "OVERLOCK", 350), op("Sleeves", "OVERLOCK", 700), op("Hem", "COVERSTITCH", 450));
        var result = LineBalancer.balance(ops, operators(6), 8_000);
        var counts = result.stations().stream().map(s -> s.operators().size()).toList();
        assertEquals(List.of(2, 2, 2), counts, "sleeves get the 1st extra (700), hem the 2nd (450), then shoulders win the 350/350 tie");
        assertEquals(350, result.bottleneckMilli(), "sleeves: 700 ÷ 2");
        assertTrue(result.bottleneck(result.stations().get(1)));
        assertFalse(result.bottleneck(result.stations().getFirst()));
        assertEquals(6, result.stations().stream().mapToInt(s -> s.operators().size()).sum(), "every operator has a place");
    }

    @Test
    void operatorsAreChosenByExperienceOnTheStationsMachines() {
        var ops = List.of(op("Overlock work", "OVERLOCK", 900), op("Hemming", "COVERSTITCH", 600));
        var hemmer = operator("AYSE", Map.of("COVERSTITCH", 50_000L), 9_000);
        var overlocker = operator("MEHMET", Map.of("OVERLOCK", 80_000L), 8_000);
        var result = LineBalancer.balance(ops, List.of(hemmer, overlocker), 8_000);
        assertEquals("MEHMET", result.stations().get(0).operators().getFirst().code());
        assertEquals("AYSE", result.stations().get(1).operators().getFirst().code());
        // without history, the higher measured efficiency takes the heaviest station
        var fast = operator("FAST", Map.of(), 9_500);
        var slow = operator("SLOW", Map.of(), 7_000);
        assertEquals("FAST", LineBalancer.balance(ops, List.of(slow, fast), 8_000).stations().getFirst().operators().getFirst().code());
    }

    @Test
    void invalidInputIsRefused() {
        var ops = List.of(op("A", "IRON", 100));
        assertThrows(IllegalArgumentException.class, () -> LineBalancer.balance(List.of(), operators(1), 8_000));
        assertThrows(IllegalArgumentException.class, () -> LineBalancer.balance(ops, List.of(), 8_000));
        assertThrows(IllegalArgumentException.class, () -> LineBalancer.balance(ops, operators(1), 0));
        assertThrows(IllegalArgumentException.class, () -> new Operation("A", "IRON", 0));
    }
}
