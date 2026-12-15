package com.regulon.routing;

import com.regulon.common.domain.ErrorCode;
import com.regulon.inventory.domain.MaterialUnit;
import com.regulon.materials.domain.BomComponentInput;
import com.regulon.pricing.domain.CostSettings;
import com.regulon.pricing.domain.OrderProfitLine;
import com.regulon.pricing.domain.PriceTier;
import com.regulon.pricing.domain.ProductPricing;
import com.regulon.products.domain.GarmentType;
import com.regulon.routing.domain.*;
import com.regulon.security.domain.Role;
import com.regulon.support.BackendTest;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class EasyEntryTest extends BackendTest {
    private static final LocalDate TODAY = LocalDate.now();

    private record Style(long product, long small, long large, long fabric) { }

    /** Two sizes, fabric 100 TRY/m (S 1.2 m, L 1.5 m) and a 2 TRY label; TRY price list 1+ 300.00, 500+ 280.00. */
    private Style style(String code) {
        var product = backend.products().create(admin, code, "Tee " + code);
        var small = backend.products().createVariant(admin, product.id(), code + "-S", "S", "WHITE");
        var large = backend.products().createVariant(admin, product.id(), code + "-L", "L", "WHITE");
        long fabric = backend.materials().create(admin, "FAB-" + code, "Jersey", MaterialUnit.METER).id();
        long label = backend.materials().create(admin, "LBL-" + code, "Label", MaterialUnit.PIECE).id();
        backend.boms().createVersion(admin, small.id(), "V1", List.of(new BomComponentInput(fabric, 1_200), new BomComponentInput(label, 1_000)));
        backend.boms().createVersion(admin, large.id(), "V1", List.of(new BomComponentInput(fabric, 1_500), new BomComponentInput(label, 1_000)));
        backend.pricing().setMaterialCost(admin, fabric, 10_000);
        backend.pricing().setMaterialCost(admin, label, 200);
        backend.pricing().savePricing(admin, new ProductPricing(product.id(), "TRY", 3_000, 1_000, null,
                List.of(new PriceTier(1, 30_000), new PriceTier(500, 28_000))));
        return new Style(product.id(), small.id(), large.id(), fabric);
    }

    private long draftOrder(String number) {
        var customer = backend.customers().create(admin, "C-" + number, "Buyer " + number, null, null);
        return backend.orders().create(admin, number, customer.id()).id();
    }

    private static Map<Long, Long> grid(long... variantQuantity) {
        var result = new LinkedHashMap<Long, Long>();
        for (int i = 0; i < variantQuantity.length; i += 2) result.put(variantQuantity[i], variantQuantity[i + 1]);
        return result;
    }

    // ------------------------------------------------------------------ size × colour grid

    @Test
    void gridAddsUpdatesAndRemovesLinesAndRepricesOnce() {
        var style = style("T1");
        var other = style("T2");
        long order = draftOrder("SO-1");
        backend.orders().addLine(admin, order, other.small(), 5);
        var lines = backend.orders().setProductQuantities(admin, order, style.product(), grid(style.small(), 300, style.large(), 300));
        assertEquals(3, lines.size());
        var prices = backend.pricing().orderProfit(admin, order).lines().stream().map(OrderProfitLine::unitPriceMinor).toList();
        assertEquals(List.of(30_000L, 28_000L, 28_000L), prices); // 600 tees of T1 reach the 500+ break

        lines = backend.orders().setProductQuantities(admin, order, style.product(), grid(style.small(), 0, style.large(), 120));
        assertEquals(2, lines.size());
        assertEquals(120L, lines.stream().filter(l -> l.variantId() == style.large()).findFirst().orElseThrow().quantity());
        assertTrue(lines.stream().anyMatch(l -> l.variantId() == other.small()), "lines of other products stay");
        assertEquals(30_000L, backend.pricing().orderProfit(admin, order).lines().stream()
                .filter(l -> l.variantId() == style.large()).findFirst().orElseThrow().unitPriceMinor());
    }

    @Test
    void gridRejectsForeignVariantsNegativeQuantitiesAndConfirmedOrders() {
        var style = style("T1");
        var other = style("T2");
        long order = draftOrder("SO-1");
        fails(ErrorCode.INVALID_INPUT, () -> backend.orders().setProductQuantities(admin, order, style.product(), grid(other.small(), 5)));
        fails(ErrorCode.INVALID_INPUT, () -> backend.orders().setProductQuantities(admin, order, style.product(), grid(style.small(), -1)));
        assertTrue(backend.orders().lines(admin, order).isEmpty(), "a rejected grid changes nothing");
        backend.orders().setProductQuantities(admin, order, style.product(), grid(style.small(), 10));
        backend.orders().confirm(admin, order);
        fails(ErrorCode.BUSINESS_RULE, () -> backend.orders().setProductQuantities(admin, order, style.product(), grid(style.small(), 20)));
    }

    // ------------------------------------------------------------------ operation library and routings

    @Test
    void libraryIsSeededAndEditable() {
        var library = backend.routing().library(admin);
        assertEquals(30, library.size());
        var shoulder = library.getFirst();
        assertEquals("SHOULDER-JOIN", shoulder.code());
        assertEquals(Machine.OVERLOCK, shoulder.machine());
        var updated = backend.routing().updateOperation(admin, shoulder.id(), "Join shoulders", Machine.OVERLOCK, 380);
        assertEquals("SHOULDER-JOIN", updated.code());
        assertEquals(380, updated.samMilli());
        var custom = backend.routing().createOperation(admin, "pocket-patch", "Patch pocket", Machine.LOCKSTITCH, 950);
        assertEquals("POCKET-PATCH", custom.code());
        fails(ErrorCode.DUPLICATE_OPERATION, () -> backend.routing().createOperation(admin, "POCKET-PATCH", "Again", Machine.LOCKSTITCH, 100));
        fails(ErrorCode.INVALID_INPUT, () -> backend.routing().createOperation(admin, "ZERO", "Zero minutes", Machine.MANUAL, 0));
    }

    @Test
    void standardRoutingsFollowTheGarmentType() {
        var tee = backend.routing().standardRouting(admin, GarmentType.T_SHIRT);
        assertEquals(14, tee.size());
        assertEquals("Join shoulders with tape", tee.getFirst().name());
        assertEquals("Fold, tag and bag", tee.getLast().name());
        var polo = backend.routing().standardRouting(admin, GarmentType.POLO);
        assertTrue(polo.stream().anyMatch(s -> s.machine() == Machine.BUTTONHOLE));
        assertEquals(9, backend.routing().standardRouting(admin, GarmentType.DRESS).size(), "basic routing for types without a template");
        assertTrue(RoutingTemplates.hasTemplate(GarmentType.HOODIE));
    }

    @Test
    void routingIsSavedCopiedAndCleared() {
        var style = style("T1");
        var other = backend.products().create(admin, "T9", "Other");
        var steps = backend.routing().standardRouting(admin, GarmentType.T_SHIRT);
        var saved = backend.routing().saveRouting(admin, style.product(), steps);
        assertEquals(steps, saved.steps());
        long total = steps.stream().mapToLong(RoutingStep::samMilli).sum();
        assertEquals(total, saved.totalSamMilli());
        assertEquals(Map.of(style.product(), total), backend.routing().totalSam(admin));
        assertTrue(saved.samByMachine().get(Machine.COVERSTITCH) > 0);

        var free = new RoutingStep(null, "Heat transfer logo", Machine.OTHER, 1_250);
        var edited = backend.routing().saveRouting(admin, style.product(), List.of(free, steps.getFirst()));
        assertEquals(List.of(free, steps.getFirst()), edited.steps());

        var copied = backend.routing().copyRouting(admin, style.product(), other.id());
        assertEquals(edited.steps(), copied.steps());
        fails(ErrorCode.INVALID_INPUT, () -> backend.routing().copyRouting(admin, style.product(), style.product()));
        fails(ErrorCode.NOT_FOUND, () -> backend.routing().saveRouting(admin, style.product(),
                List.of(new RoutingStep(9_999L, "Ghost", Machine.MANUAL, 100))));

        backend.routing().saveRouting(admin, style.product(), List.of());
        assertTrue(backend.routing().routing(admin, style.product()).steps().isEmpty());
        fails(ErrorCode.INVALID_INPUT, () -> backend.routing().copyRouting(admin, style.product(), other.id()));
    }

    @Test
    void capacityAndLabourArithmetic() {
        assertEquals(576, ProductRouting.pieces(8_000, 12, 480, 8_000)); // 12 × 480 × 0.8 / 8
        assertEquals(0, ProductRouting.pieces(0, 12, 480, 8_000));
        assertEquals(4_500, new CostSettings(450, 8_000).labourMinor(8_000)); // 8 min × 4.50 / 0.8 = 45.00
        assertEquals(2_250, new CostSettings(450, 10_000).labourMinor(5_000));
        fails(ErrorCode.INVALID_INPUT, () -> new CostSettings(450, 500));
    }

    // ------------------------------------------------------------------ labour from operations

    @Test
    void routingReplacesManualLabourInCosts() {
        var style = style("T1");
        // manual labour: S = 122.00 + 30.00 = 152.00 + 10 % = 167.20
        assertEquals(16_720L, backend.pricing().sheet(admin, style.product()).variants().getFirst().totalMinor());
        assertNull(backend.pricing().sheet(admin, style.product()).routingSamMilli());

        backend.routing().saveRouting(admin, style.product(), List.of(new RoutingStep(null, "Sew", Machine.OVERLOCK, 8_000)));
        var sheet = backend.pricing().sheet(admin, style.product());
        assertEquals(8_000L, sheet.routingSamMilli());
        assertEquals(4_500L, sheet.routingLabourMinor());
        // S = 122.00 + 45.00 = 167.00 + 10 % = 183.70
        assertEquals(4_500L, sheet.variants().getFirst().labourMinor());
        assertEquals(18_370L, sheet.variants().getFirst().totalMinor());

        assertEquals(new CostSettings(450, 8_000), backend.pricing().costSettings(admin));
        backend.pricing().saveCostSettings(admin, new CostSettings(500, 10_000));
        assertEquals(17_820L, backend.pricing().sheet(admin, style.product()).variants().getFirst().totalMinor()); // 122 + 40 + 16.20

        long order = draftOrder("SO-1");
        backend.orders().setProductQuantities(admin, order, style.product(), grid(style.small(), 10));
        backend.orders().confirm(admin, order);
        assertEquals(17_820L, backend.pricing().orderProfit(admin, order).lines().getFirst().unitCostMinor());
    }

    // ------------------------------------------------------------------ commercial summary

    @Test
    void summaryReportsConfirmedRevenueMarginPipelineAndTopProducts() {
        var tee = style("T1");
        var polo = style("T2");
        long first = draftOrder("SO-1");
        backend.orders().setProductQuantities(admin, first, tee.product(), grid(tee.small(), 10));
        backend.orders().setProductQuantities(admin, first, polo.product(), grid(polo.large(), 2));
        backend.orders().confirm(admin, first);
        long draft = draftOrder("SO-2");
        backend.orders().setProductQuantities(admin, draft, tee.product(), grid(tee.large(), 4));
        long cancelled = draftOrder("SO-3");
        backend.orders().setProductQuantities(admin, cancelled, tee.product(), grid(tee.large(), 50));
        backend.orders().cancel(admin, cancelled);

        var summary = backend.pricing().commercialSummary(admin, TODAY.minusDays(1), TODAY.plusDays(1));
        assertEquals(1, summary.confirmedOrders());
        assertEquals(1, summary.draftOrders());
        assertEquals(360_000L, summary.revenueBaseMinor()); // 10 × 300 + 2 × 300
        assertEquals(167_200L + 2 * 20_020L, summary.costBaseMinor());
        assertEquals(120_000L, summary.draftValueBaseMinor());
        assertEquals(List.of("T1", "T2"), summary.topProducts().stream().map(p -> p.code()).toList());
        assertEquals(10L, summary.topProducts().getFirst().quantity());
        assertEquals(4_427, summary.topProducts().getFirst().marginBp()); // (3000 - 1672) / 3000

        var empty = backend.pricing().commercialSummary(admin, TODAY.minusYears(2), TODAY.minusYears(1));
        assertEquals(0, empty.confirmedOrders());
        assertNull(empty.marginBp());
        fails(ErrorCode.INVALID_INPUT, () -> backend.pricing().commercialSummary(admin, TODAY, TODAY.minusDays(1)));
    }

    // ------------------------------------------------------------------ permissions

    @Test
    void viewersCannotChangeRoutingsSettingsOrGrids() {
        var style = style("T1");
        long order = draftOrder("SO-1");
        var viewer = user("viewer", Role.VIEWER);
        fails(ErrorCode.AUTHORIZATION, () -> backend.routing().saveRouting(viewer, style.product(), List.of()));
        fails(ErrorCode.AUTHORIZATION, () -> backend.routing().createOperation(viewer, "X", "X", Machine.MANUAL, 10));
        fails(ErrorCode.AUTHORIZATION, () -> backend.pricing().saveCostSettings(viewer, new CostSettings(1, 10_000)));
        fails(ErrorCode.AUTHORIZATION, () -> backend.orders().setProductQuantities(viewer, order, style.product(), grid(style.small(), 1)));
        assertEquals(30, backend.routing().library(viewer).size());
        assertNotNull(backend.pricing().commercialSummary(viewer, TODAY, TODAY));
    }
}
