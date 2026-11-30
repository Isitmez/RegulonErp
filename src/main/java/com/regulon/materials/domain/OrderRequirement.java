package com.regulon.materials.domain;

import com.regulon.inventory.domain.MaterialUnit;
import java.util.List;

/**
 * One order's requirement in detail: its lines with the recipe used for the unplanned quantity (planned work orders use
 * their recipe snapshot) and its materials with what stock and open purchases cover and what stays short.
 */
public record OrderRequirement(RequirementsOverview.OrderNeed order, List<Line> lines, List<Material> materials) {
    public OrderRequirement { lines = List.copyOf(lines); materials = List.copyOf(materials); }

    /** A selectable recipe version of a variant. */
    public record Option(long id, String version) { }

    /**
     * An order line: ordered, planned in work orders and already cut pieces; {@code bomVersionId} is the recipe for the
     * unplanned pieces (null when they need none or there is none: {@code missingRecipe}).
     */
    public record Line(long lineId, long variantId, String sku, long productId, String productCode, String productName, String size, String colour,
                       long quantity, long planned, long cut, Long bomVersionId, String bomVersion, boolean missingRecipe, List<Option> options) {
        public Line { options = List.copyOf(options); }
        public long unplanned() { return Math.max(0, quantity - planned); }
    }

    /**
     * A material of the order: remaining need, covered from free stock and from open purchase orders, short, unit cost;
     * {@code customerSupplied} when the customer's own warehouse stock covers it (then {@code supplier} is the customer).
     */
    public record Material(long materialId, String code, String name, MaterialUnit unit, long need, long fromStock, long fromOrders, long shortage,
                           Long unitCostMinor, boolean customerSupplied, Long supplierId, String supplier) {
        public Long shortageValueMinor() {
            return unitCostMinor == null || shortage == 0 ? null : com.regulon.costing.domain.MinorMoney.materialCost(shortage, unitCostMinor);
        }
    }
}
