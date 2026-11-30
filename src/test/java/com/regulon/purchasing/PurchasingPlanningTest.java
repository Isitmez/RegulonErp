package com.regulon.purchasing;

import com.regulon.common.domain.ErrorCode;
import com.regulon.inventory.domain.MaterialUnit;
import com.regulon.materials.domain.BomComponentInput;
import com.regulon.purchasing.domain.*;
import com.regulon.security.domain.Role;
import com.regulon.support.BackendTest;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class PurchasingPlanningTest extends BackendTest {
    private static final LocalDate TODAY = LocalDate.now();

    // ------------------------------------------------------------------ one-step purchase orders

    @Test
    void oneStepOrderCarriesCurrencyPricesExpectedDateAndCanBePlaced() {
        var data = masterData();
        long label = backend.materials().create(admin, "LBL", "Label", MaterialUnit.PIECE).id();
        backend.currencies().setRate(admin, "USD", TODAY, 40_000_000);
        var order = backend.purchasing().createOrder(admin, "PO-1", data.supplier(), "usd", TODAY.plusDays(10),
                List.of(new PurchaseLineInput(data.fabric(), 100_000, 350L), new PurchaseLineInput(label, 500_000, 4L)), true);
        assertEquals(PurchaseStatus.ORDERED, order.status());
        assertEquals(2, order.lines().size());
        var value = backend.purchasing().valuation(admin, order.id());
        assertTrue(value.rateLocked()); assertEquals(35_000L + 2_000L, value.totalMinor());
        var row = backend.purchasing().overview(admin).orders().getFirst();
        assertEquals(TODAY.plusDays(10), row.expected()); assertEquals("Supplier", row.supplier());
        assertEquals(600_000, row.ordered()); assertFalse(row.late(TODAY));
        assertEquals("USD", backend.purchasing().lastCurrency(admin, data.supplier()).orElseThrow());
        assertEquals(350L, backend.purchasing().lastPrices(admin, data.supplier()).get(data.fabric()).unitPriceMinor());
        backend.purchasing().setExpected(admin, order.id(), TODAY.minusDays(1));
        assertTrue(backend.purchasing().overview(admin).orders().getFirst().late(TODAY));
    }

    @Test
    void oneStepOrderValidation() {
        var data = masterData();
        long label = backend.materials().create(admin, "LBL", "Label", MaterialUnit.PIECE).id();
        fails(ErrorCode.INVALID_INPUT, () -> backend.purchasing().createOrder(admin, "PO-1", data.supplier(), "TRY", null,
                List.of(new PurchaseLineInput(data.fabric(), 1_000, null), new PurchaseLineInput(data.fabric(), 2_000, null)), false));
        fails(ErrorCode.INVALID_INPUT, () -> backend.purchasing().createOrder(admin, "PO-1", data.supplier(), "TRY", null,
                List.of(new PurchaseLineInput(label, 1_500, null)), false));
        fails(ErrorCode.BUSINESS_RULE, () -> backend.purchasing().createOrder(admin, "PO-1", data.supplier(), "EUR", null,
                List.of(new PurchaseLineInput(data.fabric(), 1_000, 100L)), true)); // placing needs a EUR rate
        assertTrue(backend.purchasing().list(admin).isEmpty(), "rejected orders create nothing");
    }

    // ------------------------------------------------------------------ receiving rolls

    @Test
    void severalRollsAreReceivedInOneStep() {
        var data = masterData();
        var order = backend.purchasing().createOrder(admin, "PO-1", data.supplier(), "TRY", null, List.of(new PurchaseLineInput(data.fabric(), 100_000, 9_000L)), true);
        long line = order.lines().getFirst().id();
        fails(ErrorCode.BUSINESS_RULE, () -> backend.purchasing().receiveMany(admin, order.id(), key(), data.warehouse(),
                List.of(new com.regulon.purchasing.domain.ReceiptLineInput(line, "LOT-1", "R01", 60_000), new com.regulon.purchasing.domain.ReceiptLineInput(line, "LOT-1", "R02", 50_000))));
        var receipts = backend.purchasing().receiveMany(admin, order.id(), "RC-1", data.warehouse(), List.of(
                new com.regulon.purchasing.domain.ReceiptLineInput(line, "LOT-1", "R01", 40_000),
                new com.regulon.purchasing.domain.ReceiptLineInput(line, "LOT-1", "R02", 35_000),
                new com.regulon.purchasing.domain.ReceiptLineInput(line, "LOT-1", "R03", 25_000)));
        assertEquals(3, receipts.size());
        assertEquals(3, backend.inventory().lots(admin, data.warehouse(), 10, 0).size());
        assertEquals(PurchaseStatus.RECEIVED, backend.purchasing().get(admin, order.id()).status());
        assertEquals(9_000L, backend.pricing().materialCosts(admin).get(data.fabric()).unitCostMinor());
    }

    // ------------------------------------------------------------------ suggestions

    private record Shortage(MasterData data, long production) { }

    /** A planned production of 100 pieces at 1.5 m each with only 20 m of fabric in stock. */
    private Shortage shortage() {
        var order = confirmedOrder(100);
        var data = order.data();
        var bom = backend.boms().createVersion(admin, data.variant(), "V1", List.of(new BomComponentInput(data.fabric(), 1_500)));
        receiveFabric(data, 20_000, "R1");
        var production = backend.production().create(admin, "PR-1", order.line(), bom.id(), 100, TODAY, TODAY.plusDays(5));
        return new Shortage(data, production.id());
    }

    @Test
    void openProductionShortagesBecomeSuggestionsAndOrders() {
        var s = shortage();
        var suggestions = backend.purchasing().suggestions(admin);
        assertEquals(1, suggestions.size());
        var fabric = suggestions.getFirst();
        assertEquals(150_000, fabric.needed()); assertEquals(20_000, fabric.available()); assertEquals(0, fabric.onOrder());
        assertEquals(130_000, fabric.shortage()); assertEquals(130_000, fabric.suggested());
        assertEquals(s.data().supplier(), fabric.supplierId()); assertEquals("TRY", fabric.currency());

        var created = backend.purchasing().createFromSuggestions(admin, Map.of(s.data().fabric(), 130_000L), Map.of(s.data().fabric(), s.data().supplier()), TODAY.plusDays(7));
        assertEquals(1, created.size());
        assertEquals(PurchaseStatus.DRAFT, created.getFirst().status());
        assertEquals("PO-0001", created.getFirst().orderNumber());
        assertEquals(130_000, created.getFirst().lines().getFirst().quantity());
        assertTrue(backend.purchasing().suggestions(admin).isEmpty(), "the draft purchase covers the shortage");
    }

    @Test
    void suggestionsRoundUpAndSkipCustomerFabric() {
        var s = shortage();
        backend.purchasing().createOrder(admin, "PO-X", s.data().supplier(), "TRY", null, List.of(new PurchaseLineInput(s.data().fabric(), 129_500, null)), false);
        assertEquals(1_000, backend.purchasing().suggestions(admin).getFirst().suggested(), "500 thousandths short rounds up to one metre");
        var own = backend.warehouses().create(admin, "W-C1", "Customer fabric");
        backend.warehouses().setOwner(admin, own.id(), s.data().customer());
        backend.inventory().receipt(admin, key(), s.data().fabric(), own.id(), "C1", "R1", 1_000);
        assertTrue(backend.purchasing().suggestions(admin).isEmpty(), "the customer supplies this fabric");
        fails(ErrorCode.INVALID_INPUT, () -> backend.purchasing().createFromSuggestions(admin, Map.of(s.data().fabric(), 1_000L), Map.of(), null));
    }

    @Test
    void viewersCannotOrder() {
        var data = masterData();
        var viewer = user("viewer", Role.VIEWER);
        fails(ErrorCode.AUTHORIZATION, () -> backend.purchasing().createOrder(viewer, "PO-1", data.supplier(), "TRY", null, List.of(new PurchaseLineInput(data.fabric(), 1_000, null)), false));
        assertNotNull(backend.purchasing().overview(viewer));
    }
}
