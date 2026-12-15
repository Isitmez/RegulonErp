package com.regulon.cutting.domain;

import com.regulon.production.domain.ProductionStatus;
import java.time.LocalDate;
import java.util.List;

/**
 * Work orders of one order, product and colour that still have pieces to cut: what one lay can combine. {@code fabric}
 * is null when the recipe has no metre or kilogram material; {@code fabricAvailable} counts company stock and the
 * customer's own fabric (thousandths of the fabric's unit).
 */
public record LayGroup(long orderId, String orderNumber, String customer, long productId, String productCode, String productName,
                       String colour, LocalDate due, LayFabric fabric, long fabricAvailable, List<Size> sizes) {
    public LayGroup { sizes = List.copyOf(sizes); }

    /**
     * One size: {@code open} pieces are not in any cutting batch yet, {@code cut} pieces are cut. {@code fabricPerPiece}
     * is the recipe's main fabric per garment (thousandths), 0 when this size's recipe does not use the group's fabric.
     */
    public record Size(long productionId, String productionNumber, String size, ProductionStatus status, long quantity, long open,
                       long cut, long fabricPerPiece) { }

    public long open() { return sizes.stream().mapToLong(Size::open).sum(); }
}
