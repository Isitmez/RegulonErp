package com.regulon.routing.domain;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import static com.regulon.masterdata.domain.MasterDataValidation.*;

/** Ordered sewing operations of a product; sizes and colours share one routing. */
public record ProductRouting(long productId, List<RoutingStep> steps) {
    public ProductRouting {
        id(productId);
        if (steps == null || steps.size() > 200 || steps.stream().anyMatch(java.util.Objects::isNull)) invalid("A routing has at most 200 operations");
        steps = List.copyOf(steps);
    }

    public long totalSamMilli() { return steps.stream().mapToLong(RoutingStep::samMilli).sum(); }

    /** Minutes (thousandths) per machine type, in machine order. */
    public Map<Machine, Long> samByMachine() {
        var result = new EnumMap<Machine, Long>(Machine.class);
        for (var step : steps) result.merge(step.machine(), step.samMilli(), Long::sum);
        return result;
    }

    /** Whole pieces a line can sew: operators × minutes × efficiency ÷ SAM. Zero without operations. */
    public static long pieces(long totalSamMilli, int operators, long minutes, int efficiencyBp) {
        if (totalSamMilli <= 0 || operators <= 0 || minutes <= 0 || efficiencyBp <= 0) return 0;
        return java.math.BigInteger.valueOf(operators).multiply(java.math.BigInteger.valueOf(minutes))
                .multiply(java.math.BigInteger.valueOf(efficiencyBp)).multiply(java.math.BigInteger.valueOf(1_000))
                .divide(java.math.BigInteger.valueOf(totalSamMilli).multiply(java.math.BigInteger.valueOf(10_000))).longValue();
    }
}
