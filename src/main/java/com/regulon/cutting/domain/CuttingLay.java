package com.regulon.cutting.domain;

import com.regulon.inventory.domain.MaterialUnit;
import java.util.List;

/**
 * A lay (pastal) and its cutting batches, one per size. Fabric figures are for the main fabric in thousandths of its
 * unit: {@code plannedFabric} from the marker, recipe, allocated, and after completion gross consumption and waste.
 */
public record CuttingLay(long id, String layNumber, long orderId, String orderNumber, String customer, long productId, String productCode,
                         String productName, String colour, LayFabric fabric, int markerLengthMm, int plies, int endAllowanceMm,
                         int allowanceBp, long plannedFabric, LayStatus status, String createdAt, String completedAt, List<Batch> batches, List<Roll> rolls) {
    public CuttingLay { batches = List.copyOf(batches); rolls = List.copyOf(rolls); }

    public record Batch(long cuttingId, String cuttingNumber, long productionId, String productionNumber, String size, int ratio, long quantity,
                        CuttingStatus status, long recipeFabric, long allocatedFabric, long grossFabric, long wasteFabric) { }

    /** A lot or roll reserved for the lay, summed over its batches. */
    public record Roll(long lotId, String lotCode, String rollCode, String shade, String warehouse, long materialId, String materialCode, String materialName,
                       MaterialUnit unit, long allocated) { }

    public long pieces() { return batches.stream().filter(b -> b.status() != CuttingStatus.CANCELLED).mapToLong(Batch::quantity).sum(); }
    public int garments() { return batches.stream().filter(b -> b.status() != CuttingStatus.CANCELLED).mapToInt(Batch::ratio).sum(); }
    public long recipeFabric() { return batches.stream().filter(b -> b.status() != CuttingStatus.CANCELLED).mapToLong(Batch::recipeFabric).sum(); }
    public long allocatedFabric() { return batches.stream().filter(b -> b.status() != CuttingStatus.CANCELLED).mapToLong(Batch::allocatedFabric).sum(); }
    public long grossFabric() { return batches.stream().mapToLong(Batch::grossFabric).sum(); }
    public long wasteFabric() { return batches.stream().mapToLong(Batch::wasteFabric).sum(); }

    /** Waste share of the consumed main fabric in basis points, or null before anything was consumed. */
    public Integer wasteBp() { long gross = grossFabric(); return gross == 0 ? null : (int) Math.round(wasteFabric() * 10_000.0 / gross); }
}
