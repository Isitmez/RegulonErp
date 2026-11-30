package com.regulon.materials.domain;

import com.regulon.inventory.domain.MaterialUnit;
import com.regulon.orders.domain.OrderStatus;
import java.time.LocalDate;
import java.util.List;

/**
 * What open orders still need, covered in priority order (confirmed before draft, earliest due date first) from company
 * stock and then open purchase orders; materials a customer keeps in their own warehouse are covered from that stock.
 * Quantities are thousandths of the material's unit, money TRY minor units.
 */
public record RequirementsOverview(List<OrderNeed> orders, List<MaterialNeed> materials) {
    public RequirementsOverview { orders = List.copyOf(orders); materials = List.copyOf(materials); }

    /**
     * An order's remaining need: lines, pieces, lines whose unplanned quantity has no recipe, materials it needs and
     * how many of them stay short, the value of the shortage and coverage (share of materials fully covered, basis points).
     */
    public record OrderNeed(long orderId, String orderNumber, String customer, OrderStatus status, LocalDate due, long pieces, int lines,
                            int linesWithoutRecipe, int materials, int materialsShort, long shortageValueMinor, int coverageBp) { }

    /**
     * A material over all open orders (company stock only): remaining need, free stock, open purchase quantity, what stays
     * short, its value, the earliest due date of an order left short, those orders and the material's last supplier.
     */
    public record MaterialNeed(long materialId, String code, String name, MaterialUnit unit, long need, long available, long onOrder, long shortage,
                               Long unitCostMinor, Long shortageValueMinor, LocalDate firstShortDue, List<String> shortOrders, Long supplierId, String supplier) {
        public MaterialNeed { shortOrders = List.copyOf(shortOrders); }
    }
}
