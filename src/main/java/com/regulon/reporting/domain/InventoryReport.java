package com.regulon.reporting.domain;

import com.regulon.inventory.domain.MaterialUnit;
import java.time.LocalDate;
import java.util.List;

/**
 * Stock in TRY at current material costs: company stock value per category, receipts and consumption of the period per
 * material (stock count adjustments separately), and slow-moving lots without a movement for {@code slowDays} days.
 */
public record InventoryReport(LocalDate from, LocalDate to, long stockValueMinor, long receivedValueMinor, long consumedValueMinor,
                              long countAdjustmentMinor, int slowDays, List<Category> categories, List<Flow> flows, List<SlowLot> slow) {
    public InventoryReport { categories = List.copyOf(categories); flows = List.copyOf(flows); slow = List.copyOf(slow); }

    public record Category(String name, long valueMinor, int materials) { }
    /** A material's movements in the period: received, consumed by production, net count adjustment; values may be null without a cost. */
    public record Flow(long materialId, String code, String name, MaterialUnit unit, long received, long consumed, long adjusted,
                       Long receivedValueMinor, Long consumedValueMinor) { }
    public record SlowLot(String materialCode, String materialName, MaterialUnit unit, String lotCode, String rollCode, String warehouse,
                          long quantity, Long valueMinor, int idleDays) { }
}
