package com.regulon.inventory.domain;

import java.util.List;

/**
 * Stock of every material across warehouses. Value (TRY minor units) covers company stock with a known unit cost;
 * customer-owned fabric is counted separately and not valued.
 */
public record InventoryOverview(long valueMinor, long belowMinimum, long shortForProduction, long lots, List<MaterialStock> materials) {
    public InventoryOverview { materials = List.copyOf(materials); }

    /** Worst first: OUT (nothing available but needed or kept), SHORT (production needs more than stock and open orders), LOW (under minimum), OK. */
    public enum State { OUT, SHORT, LOW, OK }

    /**
     * One material. Quantities are thousandths of its unit: company {@code onHand}, {@code reserved} and
     * {@code available}; {@code customerOwned} on hand in customers' warehouses; {@code onOrder} still to arrive from
     * purchase orders; {@code needed} by open work orders beyond what they already reserved.
     */
    public record MaterialStock(long materialId, String code, String name, MaterialUnit unit, MaterialCategory category, long onHand, long reserved,
                                long available, long customerOwned, Long unitCostMinor, Long valueMinor, Long minimum, long onOrder, long needed,
                                int lots, State state) { }
}
