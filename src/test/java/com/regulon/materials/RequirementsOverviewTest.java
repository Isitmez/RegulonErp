package com.regulon.materials;

import com.regulon.common.domain.ErrorCode;
import com.regulon.cutting.domain.CuttingConsumptionInput;
import com.regulon.inventory.domain.MaterialUnit;
import com.regulon.materials.domain.BomComponentInput;
import com.regulon.materials.domain.OrderRequirement;
import com.regulon.materials.domain.RequirementsOverview;
import com.regulon.purchasing.domain.PurchaseLineInput;
import com.regulon.security.domain.Role;
import com.regulon.support.BackendTest;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class RequirementsOverviewTest extends BackendTest {
    private static final LocalDate TODAY = LocalDate.now();

    private long order(MasterData data, String number, long quantity, LocalDate due, boolean confirm) {
        var order = backend.orders().create(admin, number, data.customer());
        backend.orders().addLine(admin, order.id(), data.variant(), quantity);
        if (confirm) backend.orders().confirm(admin, order.id());
        if (due != null) backend.fulfillment().scheduleOrder(admin, order.id(), due);
        return order.id();
    }

    private static RequirementsOverview.OrderNeed need(RequirementsOverview overview, String number) {
        return overview.orders().stream().filter(o -> o.orderNumber().equals(number)).findFirst().orElseThrow();
    }

    private static OrderRequirement.Material material(OrderRequirement order, String code) {
        return order.materials().stream().filter(m -> m.code().equals(code)).findFirst().orElseThrow();
    }

    @Test
    void ordersAreCoveredByDueDateFromStockThenOpenPurchases() {
        var data = masterData();
        long label = backend.materials().create(admin, "LBL", "Label", MaterialUnit.PIECE).id();
        backend.boms().createVersion(admin, data.variant(), "V1", List.of(new BomComponentInput(data.fabric(), 1_500), new BomComponentInput(label, 1_000)));
        backend.pricing().setMaterialCost(admin, data.fabric(), 1_000);
        backend.pricing().setMaterialCost(admin, label, 50);
        long a = order(data, "SO-A", 100, TODAY.plusDays(10), true);
        long b = order(data, "SO-B", 80, TODAY.plusDays(5), true);
        order(data, "SO-DRAFT", 10, TODAY.plusDays(1), false);
        backend.inventory().receipt(admin, key(), data.fabric(), data.warehouse(), "LOT", "R1", 200_000);
        backend.purchasing().createOrder(admin, "PO-1", data.supplier(), "TRY", TODAY.plusDays(3), List.of(new PurchaseLineInput(data.fabric(), 60_000, 1_000L)), true);

        var overview = backend.requirements().overview(admin);
        assertEquals(List.of("SO-B", "SO-A", "SO-DRAFT"), overview.orders().stream().map(RequirementsOverview.OrderNeed::orderNumber).toList(),
                "confirmed by due date, drafts last");
        // SO-B (due first): 120 m from stock. SO-A: 80 m from stock, 60 m from the open purchase, 10 m short.
        var first = backend.requirements().order(admin, b, Map.of());
        assertEquals(120_000, material(first, "F-1").fromStock()); assertEquals(0, material(first, "F-1").shortage());
        var second = backend.requirements().order(admin, a, Map.of());
        var fabric = material(second, "F-1");
        assertEquals(150_000, fabric.need()); assertEquals(80_000, fabric.fromStock()); assertEquals(60_000, fabric.fromOrders()); assertEquals(10_000, fabric.shortage());
        assertEquals("Supplier", fabric.supplier());
        assertEquals(2, need(overview, "SO-A").materialsShort()); assertEquals(0, need(overview, "SO-A").coverageBp());
        assertEquals(15_000, need(overview, "SO-A").shortageValueMinor(), "10 m × 10.00 + 100 labels × 0.50");
        assertEquals(5_000, need(overview, "SO-B").coverageBp());
        assertEquals(100, need(overview, "SO-A").pieces());
        var fabricTotal = overview.materials().stream().filter(m -> m.code().equals("F-1")).findFirst().orElseThrow();
        assertEquals(285_000, fabricTotal.need()); assertEquals(200_000, fabricTotal.available()); assertEquals(60_000, fabricTotal.onOrder());
        assertEquals(25_000, fabricTotal.shortage()); assertEquals(List.of("SO-A", "SO-DRAFT"), fabricTotal.shortOrders());
        assertEquals(TODAY.plusDays(1), fabricTotal.firstShortDue());
        assertEquals(List.of("F-1", "LBL"), overview.materials().stream().map(RequirementsOverview.MaterialNeed::code).toList(), "short materials first, by code");
    }

    @Test
    void plannedWorkOrdersCountWhatIsNotCutAndNotReservedYet() {
        var started = startedProduction(100);
        var cut = backend.cutting().create(admin, "CUT-1", started.production(), 40);
        var allocation = backend.cutting().allocate(admin, cut.id(), started.lot(), 60_000);
        backend.cutting().complete(admin, key(), cut.id(), 40, List.of(new CuttingConsumptionInput(allocation.id(), 60_000, 0)));
        var planned = backend.cutting().create(admin, "CUT-2", started.production(), 30);
        backend.cutting().allocate(admin, planned.id(), started.lot(), 45_000);
        var detail = backend.requirements().order(admin, started.order().order(), Map.of());
        var line = detail.lines().getFirst();
        assertEquals(100, line.planned()); assertEquals(40, line.cut()); assertEquals(0, line.unplanned()); assertNull(line.bomVersionId());
        // 60 pieces still to cut × 1.5 m, minus the 45 m the planned batch already holds.
        assertEquals(45_000, material(detail, "F-1").need());
        assertEquals(60, detail.order().pieces());
    }

    @Test
    void missingRecipesAreCountedAndAnotherRecipeVersionCanBeChosen() {
        var data = masterData();
        var v1 = backend.boms().createVersion(admin, data.variant(), "V1", List.of(new BomComponentInput(data.fabric(), 1_500)));
        backend.boms().createVersion(admin, data.variant(), "V2", List.of(new BomComponentInput(data.fabric(), 1_200)));
        long large = backend.products().createVariant(admin, data.product(), "P-1-L", "L", "BLUE").id();
        var order = backend.orders().create(admin, "SO-1", data.customer());
        var medium = backend.orders().addLine(admin, order.id(), data.variant(), 10);
        var noRecipe = backend.orders().addLine(admin, order.id(), large, 5);
        backend.orders().confirm(admin, order.id());
        var overview = backend.requirements().overview(admin);
        assertEquals(1, overview.orders().getFirst().linesWithoutRecipe());
        var latest = backend.requirements().order(admin, order.id(), Map.of());
        assertEquals(12_000, material(latest, "F-1").need(), "the latest recipe (V2) is used");
        assertTrue(latest.lines().stream().filter(l -> l.lineId() == noRecipe.id()).findFirst().orElseThrow().missingRecipe());
        assertEquals(2, latest.lines().stream().filter(l -> l.lineId() == medium.id()).findFirst().orElseThrow().options().size());
        var chosen = backend.requirements().order(admin, order.id(), Map.of(medium.id(), v1.id()));
        assertEquals(15_000, material(chosen, "F-1").need());
        assertEquals("V1", chosen.lines().stream().filter(l -> l.lineId() == medium.id()).findFirst().orElseThrow().bomVersion());
        fails(ErrorCode.INVALID_INPUT, () -> backend.requirements().order(admin, order.id(), Map.of(noRecipe.id(), v1.id())));
    }

    @Test
    void customerFabricIsCoveredFromTheCustomersOwnWarehouse() {
        var data = masterData();
        backend.boms().createVersion(admin, data.variant(), "V1", List.of(new BomComponentInput(data.fabric(), 1_500)));
        long store = backend.warehouses().create(admin, "CUST", "Customer fabric").id();
        backend.warehouses().setOwner(admin, store, data.customer());
        backend.inventory().receipt(admin, key(), data.fabric(), store, "C-LOT", "R1", 50_000);
        backend.inventory().receipt(admin, key(), data.fabric(), data.warehouse(), "LOT", "R1", 500_000);
        long id = order(data, "SO-1", 100, null, true);
        var fabric = material(backend.requirements().order(admin, id, Map.of()), "F-1");
        assertTrue(fabric.customerSupplied()); assertEquals("Customer One", fabric.supplier());
        assertEquals(50_000, fabric.fromStock()); assertEquals(100_000, fabric.shortage(), "the customer still has to deliver 100 m");
        assertNull(fabric.shortageValueMinor());
        assertTrue(backend.requirements().overview(admin).materials().isEmpty(), "customer fabric is not company need");
    }

    @Test
    void closedOrdersDropOutAndViewersCanRead() {
        var data = masterData();
        backend.boms().createVersion(admin, data.variant(), "V1", List.of(new BomComponentInput(data.fabric(), 1_500)));
        long id = order(data, "SO-1", 10, null, true);
        backend.orders().cancel(admin, id);
        assertTrue(backend.requirements().overview(admin).orders().isEmpty());
        fails(ErrorCode.BUSINESS_RULE, () -> backend.requirements().order(admin, id, Map.of()));
        var viewer = user("viewer", Role.VIEWER);
        order(data, "SO-2", 10, null, true);
        assertEquals(1, backend.requirements().overview(viewer).orders().size());
    }
}
