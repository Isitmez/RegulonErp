package com.regulon.pricing;

import com.regulon.common.domain.ErrorCode;
import com.regulon.inventory.domain.*;
import com.regulon.materials.domain.BomComponentInput;
import com.regulon.pricing.domain.*;
import com.regulon.purchasing.domain.ReceiptLineInput;
import com.regulon.security.domain.Role;
import com.regulon.support.BackendTest;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class CommercialDataTest extends BackendTest {
    private static final LocalDate TODAY = LocalDate.now();

    // ------------------------------------------------------------------ currencies and rates

    @Test
    void seededCurrenciesStartWithTry() {
        var codes = backend.currencies().currencies(admin).stream().map(Currency::code).toList();
        assertEquals(List.of("TRY", "EUR", "GBP", "USD"), codes);
    }

    @Test
    void latestRateOnOrBeforeDateIsUsed() {
        backend.currencies().setRate(admin, "usd", TODAY.minusDays(2), 40_000_000);
        backend.currencies().setRate(admin, "USD", TODAY, 41_500_000);
        backend.currencies().setRate(admin, "USD", TODAY, 41_250_000); // replaces the same day
        assertEquals(41_250_000L, backend.currencies().rateOn(admin, "USD", TODAY).orElseThrow());
        assertEquals(40_000_000L, backend.currencies().rateOn(admin, "USD", TODAY.minusDays(1)).orElseThrow());
        assertTrue(backend.currencies().rateOn(admin, "USD", TODAY.minusDays(3)).isEmpty());
        assertEquals(1_000_000L, backend.currencies().rateOn(admin, "TRY", TODAY).orElseThrow());
        assertEquals(Map.of("TRY", 1_000_000L, "USD", 41_250_000L), backend.currencies().todaysRates(admin));
        assertEquals(List.of(TODAY, TODAY.minusDays(2)), backend.currencies().rates(admin, "USD", 10).stream().map(ExchangeRate::date).toList());
    }

    @Test
    void invalidRatesAndCurrenciesAreRejected() {
        fails(ErrorCode.INVALID_INPUT, () -> backend.currencies().setRate(admin, "TRY", TODAY, 1_000_000));
        fails(ErrorCode.INVALID_INPUT, () -> backend.currencies().setRate(admin, "USD", TODAY, 0));
        fails(ErrorCode.NOT_FOUND, () -> backend.currencies().setRate(admin, "CHF", TODAY, 45_000_000));
        backend.currencies().createCurrency(admin, "chf", "Swiss franc", "CHF");
        backend.currencies().setRate(admin, "CHF", TODAY, 45_000_000);
        fails(ErrorCode.DUPLICATE_OPERATION, () -> backend.currencies().createCurrency(admin, "CHF", "Again", "Fr"));
        fails(ErrorCode.INVALID_INPUT, () -> backend.currencies().createCurrency(admin, "DOLLAR", "Bad", "$"));
    }

    // ------------------------------------------------------------------ purchasing in foreign currency

    @Test
    void foreignPurchaseLocksRateAndSetsMaterialCostOnReceipt() {
        var data = masterData();
        backend.currencies().setRate(admin, "USD", TODAY, 40_000_000);
        var order = backend.purchasing().create(admin, "PO-USD", data.supplier(), "USD");
        var line = backend.purchasing().addLine(admin, order.id(), data.fabric(), 100_000, 350); // 100 m at 3.50 USD
        var draft = backend.purchasing().valuation(admin, order.id());
        assertEquals("USD", draft.currency());
        assertFalse(draft.rateLocked());
        assertEquals(35_000L, draft.totalMinor());
        assertEquals(1_400_000L, draft.totalBaseMinor());
        assertTrue(draft.fullyPriced());

        backend.purchasing().placeOrder(admin, order.id());
        backend.currencies().setRate(admin, "USD", TODAY, 50_000_000); // later rate changes do not affect a placed order
        var placed = backend.purchasing().valuation(admin, order.id());
        assertTrue(placed.rateLocked());
        assertEquals(40_000_000L, placed.rateMicros());
        fails(ErrorCode.BUSINESS_RULE, () -> backend.purchasing().setLinePrice(admin, order.id(), line.id(), 400));

        backend.purchasing().receive(admin, order.id(), "RC-1", data.warehouse(), List.of(new ReceiptLineInput(line.id(), "LOT", "R1", 100_000)));
        var cost = backend.pricing().materialCosts(admin).get(data.fabric());
        assertEquals(14_000L, cost.unitCostMinor()); // 3.50 USD × 40 = 140.00 TRY per metre
        assertEquals(CostSource.PURCHASE, cost.source());
        assertEquals("PO-USD", cost.reference());
    }

    @Test
    void placingForeignPurchaseNeedsARate() {
        var data = masterData();
        var order = backend.purchasing().create(admin, "PO-EUR", data.supplier(), "EUR");
        backend.purchasing().addLine(admin, order.id(), data.fabric(), 10_000, 500);
        var failure = fails(ErrorCode.BUSINESS_RULE, () -> backend.purchasing().placeOrder(admin, order.id()));
        assertTrue(failure.getMessage().contains("EUR"));
        assertNull(backend.purchasing().valuation(admin, order.id()).totalBaseMinor());
    }

    @Test
    void currencyAndPricesEditableWhileDraftAndRemovedLinesForgetTheirPrice() {
        var data = masterData();
        var order = backend.purchasing().create(admin, "PO-1", data.supplier());
        var line = backend.purchasing().addLine(admin, order.id(), data.fabric(), 10_000);
        assertEquals("TRY", backend.purchasing().valuation(admin, order.id()).currency());
        assertFalse(backend.purchasing().valuation(admin, order.id()).fullyPriced());
        backend.purchasing().setCurrency(admin, order.id(), "GBP");
        var priced = backend.purchasing().setLinePrice(admin, order.id(), line.id(), 1_250);
        assertEquals("GBP", priced.currency());
        assertEquals(12_500L, priced.totalMinor());
        backend.purchasing().removeLine(admin, order.id(), line.id());
        assertEquals(0L, backend.purchasing().valuation(admin, order.id()).totalMinor());
    }

    @Test
    void tryPurchaseWithoutPricesStillWorks() {
        var data = masterData();
        receiveFabric(data, 10_000, "R1");
        assertTrue(backend.pricing().materialCosts(admin).isEmpty());
    }

    // ------------------------------------------------------------------ price lists and margins

    private record Style(long product, long small, long large, long fabric, long label) { }

    /** Product with two sizes: S uses 1.2 m fabric, L uses 1.5 m, both one label. Fabric 100 TRY/m, label 2 TRY. */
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
        return new Style(product.id(), small.id(), large.id(), fabric, label);
    }

    private ProductPricing usdList(long product, Integer target) {
        return new ProductPricing(product, "USD", 3_000, 1_000, target,
                List.of(new PriceTier(500, 950), new PriceTier(1, 1_000), new PriceTier(1_000, 900)));
    }

    @Test
    void priceListRoundTripsSorted() {
        var style = style("T1");
        var saved = backend.pricing().savePricing(admin, usdList(style.product(), 4_000));
        assertEquals(List.of(1L, 500L, 1_000L), saved.tiers().stream().map(PriceTier::minQuantity).toList());
        assertEquals(950L, saved.tierFor(999).unitPriceMinor());
        assertEquals(900L, saved.tierFor(5_000).unitPriceMinor());
        assertEquals(saved, backend.pricing().pricing(admin, style.product()).orElseThrow());
        assertEquals(Map.of(style.product(), saved), backend.pricing().pricings(admin));
    }

    @Test
    void priceListValidation() {
        var style = style("T1");
        fails(ErrorCode.INVALID_INPUT, () -> new ProductPricing(style.product(), "USD", 0, 0, null, List.of(new PriceTier(10, 100))));
        fails(ErrorCode.INVALID_INPUT, () -> new ProductPricing(style.product(), "USD", 0, 0, null, List.of(new PriceTier(1, 100), new PriceTier(1, 90))));
        fails(ErrorCode.INVALID_INPUT, () -> new ProductPricing(style.product(), "USD", 0, 20_000, null, List.of(new PriceTier(1, 100))));
        fails(ErrorCode.NOT_FOUND, () -> backend.pricing().savePricing(admin,
                new ProductPricing(style.product(), "JPY", 0, 0, null, List.of(new PriceTier(1, 100)))));
    }

    @Test
    void sheetComputesVariantCostsAndTierMargins() {
        var style = style("T1");
        backend.pricing().savePricing(admin, usdList(style.product(), 4_000));
        backend.currencies().setRate(admin, "USD", TODAY, 40_000_000);
        var sheet = backend.pricing().sheet(admin, style.product());
        var small = sheet.variants().get(0);
        // S: fabric 1.2 × 100 = 120.00 + label 2.00 = 122.00; labour 30.00; overhead 10 % of 152.00 = 15.20 → 167.20
        assertEquals(12_200L, small.materialMinor());
        assertEquals(3_000L, small.labourMinor());
        assertEquals(1_520L, small.overheadMinor());
        assertEquals(16_720L, small.totalMinor());
        assertTrue(small.complete());
        // L: 150 + 2 = 152.00 + 30.00 = 182.00 + 18.20 = 200.20
        assertEquals(20_020L, sheet.variants().get(1).totalMinor());
        assertEquals(20_020L, sheet.maxCostMinor());
        assertEquals(40_000_000L, sheet.rateMicros());
        // tier 1: 10.00 USD = 400.00 TRY; margins (400-200.20)/400 = 49.95 %, (400-167.20)/400 = 58.20 %
        var first = sheet.tiers().get(0);
        assertEquals(40_000L, first.priceBaseMinor());
        assertEquals(4_995, first.minMarginBp());
        assertEquals(5_820, first.maxMarginBp());
        // target 40 %: 200.20 / 0.6 = 333.67 TRY → 8.3417 USD → rounded up 8.35
        assertEquals(835L, sheet.suggestedPriceMinor());
    }

    @Test
    void missingCostsMakeTheSheetIncomplete() {
        var style = style("T1");
        long button = backend.materials().create(admin, "BTN", "Button", MaterialUnit.PIECE).id();
        backend.boms().createVersion(admin, style.large(), "V2", List.of(new BomComponentInput(style.fabric(), 1_500), new BomComponentInput(button, 2_000)));
        backend.pricing().savePricing(admin, new ProductPricing(style.product(), "TRY", 0, 0, 3_000, List.of(new PriceTier(1, 30_000))));
        var sheet = backend.pricing().sheet(admin, style.product());
        assertEquals(List.of(button), sheet.variants().get(1).missingMaterialIds());
        assertFalse(sheet.variants().get(1).complete());
        assertNull(sheet.suggestedPriceMinor());
        assertEquals(12_200L, sheet.maxCostMinor()); // only the complete small variant
    }

    @Test
    void sheetWithoutPriceListShowsBareCosts() {
        var style = style("T1");
        var sheet = backend.pricing().sheet(admin, style.product());
        assertNull(sheet.pricing());
        assertEquals(12_200L, sheet.variants().get(0).totalMinor());
        assertTrue(sheet.tiers().isEmpty());
    }

    @Test
    void bulkRepriceByPercentChangesEveryTier() {
        var one = style("T1");
        var two = style("T2");
        var bare = backend.products().create(admin, "BARE", "No list");
        backend.pricing().savePricing(admin, usdList(one.product(), null));
        backend.pricing().savePricing(admin, usdList(two.product(), null));
        var result = backend.pricing().bulkReprice(admin, List.of(one.product(), two.product(), bare.id()), new BulkPriceRule.PercentChange(1_000));
        assertEquals(List.of(one.product(), two.product()), result.updated());
        assertEquals(Map.of(bare.id(), "No price list"), result.skipped());
        assertEquals(List.of(1_100L, 1_045L, 990L), backend.pricing().pricing(admin, one.product()).orElseThrow().tiers().stream()
                .map(PriceTier::unitPriceMinor).toList());
    }

    @Test
    void bulkRepriceByTargetMarginKeepsTierRatios() {
        var style = style("T1");
        backend.pricing().savePricing(admin, usdList(style.product(), null));
        backend.currencies().setRate(admin, "USD", TODAY, 40_000_000);
        var result = backend.pricing().bulkReprice(admin, List.of(style.product()), new BulkPriceRule.TargetMargin(4_000));
        assertEquals(List.of(style.product()), result.updated());
        var pricing = backend.pricing().pricing(admin, style.product()).orElseThrow();
        assertEquals(4_000, pricing.targetMarginBp());
        // base 8.35; 500+ was 95 % of base → 7.93; 1000+ was 90 % → 7.52
        assertEquals(List.of(835L, 793L, 752L), pricing.tiers().stream().map(PriceTier::unitPriceMinor).toList());
    }

    @Test
    void targetMarginSkipsProductsWithoutRateOrCost() {
        var style = style("T1");
        backend.pricing().savePricing(admin, usdList(style.product(), null));
        var noRate = backend.pricing().bulkReprice(admin, List.of(style.product()), new BulkPriceRule.TargetMargin(3_000));
        assertTrue(noRate.updated().isEmpty());
        assertTrue(noRate.skipped().get(style.product()).contains("USD"));
        backend.currencies().setRate(admin, "USD", TODAY, 40_000_000);
        backend.products().createVariant(admin, style.product(), "T1-XL", "XL", "WHITE");
        var noBom = backend.pricing().bulkReprice(admin, List.of(style.product()), new BulkPriceRule.TargetMargin(3_000));
        assertTrue(noBom.skipped().get(style.product()).contains("T1-XL"));
    }

    // ------------------------------------------------------------------ priced customer orders

    @Test
    void orderLinesArePricedByTotalProductQuantityAndLockedOnConfirm() {
        var style = style("T1");
        var customer = backend.customers().create(admin, "C-1", "Buyer", null, null);
        backend.pricing().savePricing(admin, usdList(style.product(), null));
        backend.currencies().setRate(admin, "USD", TODAY, 40_000_000);
        var order = backend.orders().create(admin, "SO-1", customer.id());
        var small = backend.orders().addLine(admin, order.id(), style.small(), 300);
        var draft = backend.pricing().orderProfit(admin, order.id());
        assertEquals(1_000L, draft.lines().getFirst().unitPriceMinor()); // 300 pieces → tier 1
        backend.orders().addLine(admin, order.id(), style.large(), 300);  // 600 pieces of the product → 500+ tier
        var repriced = backend.pricing().orderProfit(admin, order.id());
        assertEquals(List.of(950L, 950L), repriced.lines().stream().map(OrderProfitLine::unitPriceMinor).toList());
        assertFalse(repriced.locked());

        backend.orders().updateLine(admin, small.id(), 100); // 400 total → back to tier 1
        assertEquals(1_000L, backend.pricing().orderProfit(admin, order.id()).lines().getFirst().unitPriceMinor());

        backend.orders().confirm(admin, order.id());
        backend.currencies().setRate(admin, "USD", TODAY, 50_000_000);
        backend.pricing().setMaterialCost(admin, style.fabric(), 99_999);
        var locked = backend.pricing().orderProfit(admin, order.id());
        assertTrue(locked.locked());
        assertTrue(locked.complete());
        // revenue: 400 × 10.00 USD × 40 = 160 000.00 TRY; cost: 100 × 167.20 + 300 × 200.20 = 76 780.00 TRY
        assertEquals(16_000_000L, locked.revenueBaseMinor());
        assertEquals(7_678_000L, locked.costBaseMinor());
        assertEquals(5_201, locked.marginBp());
    }

    @Test
    void ordersWithoutPriceListsBehaveAsBefore() {
        var order = confirmedOrder(10);
        var profit = backend.pricing().orderProfit(admin, order.order());
        assertFalse(profit.complete());
        assertNull(profit.lines().getFirst().unitPriceMinor());
        backend.orders().cancel(admin, order.order());
    }

    @Test
    void confirmingAForeignPricedOrderNeedsARate() {
        var style = style("T1");
        var customer = backend.customers().create(admin, "C-1", "Buyer", null, null);
        backend.pricing().savePricing(admin, usdList(style.product(), null));
        var order = backend.orders().create(admin, "SO-1", customer.id());
        var line = backend.orders().addLine(admin, order.id(), style.small(), 10);
        fails(ErrorCode.BUSINESS_RULE, () -> backend.orders().confirm(admin, order.id()));
        backend.orders().removeLine(admin, line.id());
        assertTrue(backend.pricing().orderProfit(admin, order.id()).lines().isEmpty());
    }

    // ------------------------------------------------------------------ customer-owned fabric

    @Test
    void customerWarehouseRules() {
        var data = masterData();
        var own = backend.warehouses().create(admin, "W-C1", "Customer One fabric");
        backend.warehouses().setOwner(admin, own.id(), data.customer());
        assertEquals(Map.of(own.id(), data.customer()), backend.warehouses().owners(admin));
        assertEquals(data.customer(), backend.warehouses().owner(admin, own.id()).orElseThrow());

        // purchases cannot be received into it
        var po = backend.purchasing().create(admin, "PO-1", data.supplier());
        var poLine = backend.purchasing().addLine(admin, po.id(), data.fabric(), 10_000);
        backend.purchasing().placeOrder(admin, po.id());
        fails(ErrorCode.BUSINESS_RULE, () -> backend.purchasing().receive(admin, po.id(), "RC-1", own.id(),
                List.of(new ReceiptLineInput(poLine.id(), "LOT", "R1", 10_000))));

        // customer deliveries arrive as stock receipts; then the owner cannot change and stock cannot leave
        var lot = backend.inventory().receipt(admin, key(), data.fabric(), own.id(), "CUST-LOT", "R1", 50_000);
        fails(ErrorCode.BUSINESS_RULE, () -> backend.warehouses().setOwner(admin, own.id(), null));
        fails(ErrorCode.BUSINESS_RULE, () -> backend.transfers().create(admin, "TR-1", lot.id(), data.warehouse(), 1_000));
        var second = backend.warehouses().create(admin, "W-C1B", "Customer One overflow");
        backend.warehouses().setOwner(admin, second.id(), data.customer());
        backend.transfers().create(admin, "TR-2", lot.id(), second.id(), 1_000);
    }

    @Test
    void customerFabricIsCutOnlyForThatCustomer() {
        var started = startedProduction(10);
        var data = started.order().data();
        var other = backend.customers().create(admin, "C-2", "Other", null, null);
        var foreign = backend.warehouses().create(admin, "W-C2", "Other customer fabric");
        backend.warehouses().setOwner(admin, foreign.id(), other.id());
        var foreignLot = backend.inventory().receipt(admin, key(), data.fabric(), foreign.id(), "C2", "R1", 50_000);
        var own = backend.warehouses().create(admin, "W-C1", "Customer fabric");
        backend.warehouses().setOwner(admin, own.id(), data.customer());
        var ownLot = backend.inventory().receipt(admin, key(), data.fabric(), own.id(), "C1", "R1", 50_000);

        var cut = backend.cutting().create(admin, "CUT-1", started.production(), 10);
        fails(ErrorCode.BUSINESS_RULE, () -> backend.cutting().allocate(admin, cut.id(), foreignLot.id(), 15_000));
        assertNotNull(backend.cutting().allocate(admin, cut.id(), ownLot.id(), 15_000));
    }

    @Test
    void customerSuppliedFabricIsNotCosted() {
        var style = style("T1");
        var customer = backend.customers().create(admin, "C-1", "Buyer", null, null);
        var own = backend.warehouses().create(admin, "W-C1", "Buyer fabric");
        backend.warehouses().setOwner(admin, own.id(), customer.id());
        backend.inventory().receipt(admin, key(), style.fabric(), own.id(), "C1", "R1", 100_000);
        backend.pricing().savePricing(admin, new ProductPricing(style.product(), "TRY", 0, 0, null, List.of(new PriceTier(1, 10_000))));
        var order = backend.orders().create(admin, "SO-1", customer.id());
        backend.orders().addLine(admin, order.id(), style.small(), 10);
        backend.orders().confirm(admin, order.id());
        var profit = backend.pricing().orderProfit(admin, order.id());
        assertEquals(200L, profit.lines().getFirst().unitCostMinor()); // label only; fabric came from the customer
        assertEquals(100_000L, profit.revenueBaseMinor());
        assertEquals(2_000L, profit.costBaseMinor());
    }

    @Test
    void suggestedUnitCostsZeroCustomerFabric() {
        var started = startedProduction(5);
        var data = started.order().data();
        backend.pricing().setMaterialCost(admin, data.fabric(), 12_000);
        assertEquals(Map.of(data.fabric(), 12_000L), backend.pricing().suggestedUnitCosts(admin, started.production()));
        var own = backend.warehouses().create(admin, "W-C1", "Customer fabric");
        backend.warehouses().setOwner(admin, own.id(), data.customer());
        backend.inventory().receipt(admin, key(), data.fabric(), own.id(), "C1", "R1", 1_000);
        assertEquals(Map.of(data.fabric(), 0L), backend.pricing().suggestedUnitCosts(admin, started.production()));
    }

    // ------------------------------------------------------------------ fabric colours

    @Test
    void materialsLinkToPaletteColours() {
        var navy = backend.referenceData().createColor(admin, "NAVY", "Navy", null, "#1F2A44");
        long fabric = backend.materials().create(admin, "SJ-160", "Single jersey", MaterialUnit.METER).id();
        backend.materials().setColor(admin, fabric, navy.id());
        assertEquals(Map.of(fabric, navy.id()), backend.materials().colors(admin));
        backend.materials().setColor(admin, fabric, null);
        assertTrue(backend.materials().colors(admin).isEmpty());
        fails(ErrorCode.NOT_FOUND, () -> backend.materials().setColor(admin, fabric, 999L));
    }

    @Test
    void colourwaysCopyTheTextileCard() {
        var navy = backend.referenceData().createColor(admin, "NAVY", "Navy", null, "#1F2A44");
        var white = backend.referenceData().createColor(admin, "WHITE", "White", null, "#FFFFFF");
        long fabric = backend.materials().create(admin, "SJ-160", "Single jersey", MaterialUnit.METER).id();
        backend.materials().saveSpec(admin, new MaterialSpec(fabric, MaterialCategory.FABRIC, FabricConstruction.KNIT, "Single jersey",
                160, 1800, 50, 30, null, null, Map.of(Fiber.COTTON, 60, Fiber.POLYESTER, 40)));
        var created = backend.materials().generateColorways(admin, fabric, List.of(navy.id(), white.id()));
        assertEquals(List.of("SJ-160-NAVY", "SJ-160-WHITE"), created.stream().map(Material::code).toList());
        assertEquals("Single jersey · Navy", created.getFirst().name());
        var spec = backend.materials().spec(admin, created.getFirst().id()).orElseThrow();
        assertEquals("Navy", spec.colorReference());
        assertEquals(Map.of(Fiber.COTTON, 60, Fiber.POLYESTER, 40), spec.composition());
        assertEquals(navy.id(), backend.materials().colors(admin).get(created.getFirst().id()));
        int before = backend.materials().list(admin).size();
        fails(ErrorCode.DUPLICATE_OPERATION, () -> backend.materials().generateColorways(admin, fabric, List.of(navy.id())));
        assertEquals(before, backend.materials().list(admin).size());
    }

    // ------------------------------------------------------------------ permissions

    @Test
    void viewersCannotChangeCommercialData() {
        var style = style("T1");
        var data = masterData();
        var viewer = user("viewer", Role.VIEWER);
        fails(ErrorCode.AUTHORIZATION, () -> backend.currencies().setRate(viewer, "USD", TODAY, 1_000_000));
        fails(ErrorCode.AUTHORIZATION, () -> backend.pricing().setMaterialCost(viewer, style.fabric(), 1));
        fails(ErrorCode.AUTHORIZATION, () -> backend.pricing().savePricing(viewer, usdList(style.product(), null)));
        fails(ErrorCode.AUTHORIZATION, () -> backend.pricing().bulkReprice(viewer, List.of(style.product()), new BulkPriceRule.PercentChange(500)));
        fails(ErrorCode.AUTHORIZATION, () -> backend.warehouses().setOwner(viewer, data.warehouse(), data.customer()));
        fails(ErrorCode.AUTHORIZATION, () -> backend.materials().setColor(viewer, style.fabric(), null));
        assertNotNull(backend.pricing().sheet(viewer, style.product()));
        assertEquals(4, backend.currencies().currencies(viewer).size());
    }
}
