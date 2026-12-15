package com.regulon.demo;

import com.regulon.Backend;
import com.regulon.pricing.domain.PriceTier;
import com.regulon.pricing.domain.ProductPricing;
import com.regulon.products.domain.GarmentType;
import com.regulon.products.domain.ProductVariant;
import com.regulon.purchasing.domain.ReceiptLineInput;
import com.regulon.security.domain.Session;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Commercial demo data: exchange rates, priced purchases in USD and EUR, price lists with quantity breaks,
 * fabric colourways, a customer-owned fabric warehouse and priced customer orders. Rates and prices are
 * illustrative demo values, not market data.
 */
final class CommercialSeed {
    private final Backend backend;
    private final Session admin;

    private CommercialSeed(Backend backend, Session admin) { this.backend = backend; this.admin = admin; }

    static void seed(Backend backend, Session admin, TextileCatalogSeed.Catalog catalog, long teeId, long jerseyId,
                     long customerId, long supplierId, long warehouseId) {
        new CommercialSeed(backend, admin).run(catalog, teeId, jerseyId, customerId, supplierId, warehouseId);
    }

    private void run(TextileCatalogSeed.Catalog c, long teeId, long jerseyId, long customerId, long supplierId, long warehouseId) {
        // Seven days of illustrative rates (TRY per unit, micros).
        var today = LocalDate.now();
        for (int day = 6; day >= 0; day--) {
            var date = today.minusDays(day);
            backend.currencies().setRate(admin, "USD", date, 42_310_000L + (6 - day) * 27_500L);
            backend.currencies().setRate(admin, "EUR", date, 48_920_000L + (6 - day) * 31_000L);
            backend.currencies().setRate(admin, "GBP", date, 55_870_000L + (6 - day) * 22_000L);
        }

        // Fabric bought in USD; costs land on the material cards at receipt.
        var fabrics = backend.purchasing().create(admin, "DEMO-PO-USD-01", supplierId, "USD");
        var piqueLine = backend.purchasing().addLine(admin, fabrics.id(), c.pique(), 500_000, 190);
        var fleeceLine = backend.purchasing().addLine(admin, fabrics.id(), c.fleece(), 400_000, 280);
        var ribLine = backend.purchasing().addLine(admin, fabrics.id(), c.rib(), 150_000, 120);
        backend.purchasing().placeOrder(admin, fabrics.id());
        backend.purchasing().receive(admin, fabrics.id(), "DEMO-RC-USD-01", warehouseId, List.of(
                new ReceiptLineInput(piqueLine.id(), "PQ-2611", "R01", 500_000),
                new ReceiptLineInput(fleeceLine.id(), "FL-2611", "R01", 400_000),
                new ReceiptLineInput(ribLine.id(), "RB-2611", "R01", 150_000)));

        // Trims bought in EUR from a second supplier; partly received.
        long trimSupplier = backend.suppliers().create(admin, "EGE-TRIMS", "Ege Trims & Labels", "orders@egetrims.example", null).id();
        var trims = backend.purchasing().create(admin, "DEMO-PO-EUR-01", trimSupplier, "EUR");
        var neck = backend.purchasing().addLine(admin, trims.id(), c.neckLabel(), 5_000_000, 6);
        var care = backend.purchasing().addLine(admin, trims.id(), c.careLabel(), 5_000_000, 4);
        var buttons = backend.purchasing().addLine(admin, trims.id(), c.buttons(), 9_000_000, 3);
        var bags = backend.purchasing().addLine(admin, trims.id(), c.polybag(), 5_000_000, 5);
        backend.purchasing().placeOrder(admin, trims.id());
        backend.purchasing().receive(admin, trims.id(), "DEMO-RC-EUR-01", warehouseId, List.of(
                new ReceiptLineInput(neck.id(), "LBL-2611", "", 3_000_000),
                new ReceiptLineInput(care.id(), "LBL-2611", "", 3_000_000),
                new ReceiptLineInput(buttons.id(), "BTN-2611", "", 9_000_000),
                new ReceiptLineInput(bags.id(), "BAG-2611", "", 2_000_000)));

        // A draft GBP order waiting for approval shows editable prices.
        var draft = backend.purchasing().create(admin, "DEMO-PO-GBP-02", supplierId, "GBP");
        backend.purchasing().addLine(admin, draft.id(), c.fleece(), 300_000, 215);
        backend.purchasing().setExpected(admin, trims.id(), today.minusDays(2));   // the rest of the labels is late
        backend.purchasing().setExpected(admin, draft.id(), today.plusDays(12));

        // Single jersey bought locally in TRY: cost entered by hand; dyed colourways cost a little more.
        backend.pricing().setMaterialCost(admin, jerseyId, 7_200);
        backend.materials().setColor(admin, jerseyId, c.white());
        backend.materials().setColor(admin, c.rib(), c.white());
        backend.materials().setColor(admin, c.fleece(), c.grey());
        for (var colourway : backend.materials().generateColorways(admin, jerseyId, List.of(c.navy(), c.black())))
            backend.pricing().setMaterialCost(admin, colourway.id(), 7_650);

        // Price lists with quantity breaks.
        backend.pricing().savePricing(admin, new ProductPricing(teeId, "USD", 3_500, 1_200, 3_500,
                List.of(new PriceTier(1, 590), new PriceTier(500, 560), new PriceTier(1_000, 530))));
        backend.pricing().savePricing(admin, new ProductPricing(c.polo(), "EUR", 5_500, 1_200, 3_500,
                List.of(new PriceTier(1, 690), new PriceTier(300, 650), new PriceTier(1_000, 610))));
        backend.pricing().savePricing(admin, new ProductPricing(c.sweat(), "TRY", 7_000, 1_200, 3_000,
                List.of(new PriceTier(1, 54_990), new PriceTier(250, 51_990), new PriceTier(1_000, 48_990))));

        // Sewing operations from the standard routings: labour now follows the standard minutes.
        backend.routing().saveRouting(admin, teeId, backend.routing().standardRouting(admin, GarmentType.T_SHIRT));
        backend.routing().saveRouting(admin, c.polo(), backend.routing().standardRouting(admin, GarmentType.POLO));
        backend.routing().saveRouting(admin, c.sweat(), backend.routing().standardRouting(admin, GarmentType.SWEATSHIRT));

        // A buyer who supplies their own single jersey (fason): their fabric sits in their own warehouse.
        long nordwear = backend.customers().create(admin, "NORDWEAR", "Nordwear GmbH", "sourcing@nordwear.example", null).id();
        long nordStore = backend.warehouses().create(admin, "NORD-FABRIC", "Nordwear supplied fabric").id();
        backend.warehouses().setOwner(admin, nordStore, nordwear);
        backend.inventory().receipt(admin, "DEMO-NORD-DELIVERY-1", jerseyId, nordStore, "NW-JERSEY-01", "R01", 650_000);
        backend.inventory().receipt(admin, "DEMO-NORD-DELIVERY-2", jerseyId, nordStore, "NW-JERSEY-01", "R02", 420_000);

        var nordOrder = backend.orders().create(admin, "DEMO-SO-NORD-01", nordwear);
        for (var variant : variants(teeId, "NAVY", List.of("S", "M", "L", "XL")))
            backend.orders().addLine(admin, nordOrder.id(), variant.id(), 150);
        backend.orders().confirm(admin, nordOrder.id());

        // A confirmed sweatshirt order entered through the size × colour grid (80 per size and colour).
        var sweatOrder = backend.orders().create(admin, "DEMO-SO-SWEAT-03", customerId);
        var sweatGrid = new java.util.LinkedHashMap<Long, Long>();
        for (var variant : backend.products().listVariants(admin, c.sweat())) sweatGrid.put(variant.id(), variant.color().equals("HEATHER GREY") ? 80L : 40L);
        backend.orders().setProductQuantities(admin, sweatOrder.id(), c.sweat(), sweatGrid);
        backend.orders().confirm(admin, sweatOrder.id());

        // Production planned in one click for both confirmed orders, with due dates; work in progress on the first tees.
        backend.fulfillment().scheduleOrder(admin, nordOrder.id(), today.plusDays(21));
        backend.fulfillment().scheduleOrder(admin, sweatOrder.id(), today.plusDays(7));
        var nordPlan = backend.production().planOrder(admin, nordOrder.id(), today);
        backend.production().planOrder(admin, sweatOrder.id(), nordPlan.items().getLast().end().plusDays(1));
        long first = nordPlan.items().get(0).productionId(), second = nordPlan.items().get(1).productionId();
        backend.production().start(admin, first);
        backend.production().start(admin, second);
        var cut = backend.cutting().create(admin, backend.numbering().next(admin, com.regulon.numbering.DocumentType.CUTTING), first, 150);
        backend.cutting().autoAllocate(admin, cut.id(), 300);
        backend.cutting().complete(admin, "DEMO-NORD-CUT-1", cut.id(), 150, backend.cutting().suggestConsumption(admin, cut.id()).inputs());
        var sewing = backend.sewing().receive(admin, backend.numbering().next(admin, com.regulon.numbering.DocumentType.SEWING), cut.id(), 150);
        backend.sewing().recordOutputs(admin, "DEMO-NORD-SEW-1", today.minusDays(5), List.of(new com.regulon.sewing.domain.SewingOutputInput(sewing.id(), 96, 2, "Needle damage")));

        // A draft polo order from the demo customer: prices follow the quantity tiers as lines change.
        var poloOrder = backend.orders().create(admin, "DEMO-SO-POLO-02", customerId);
        for (var variant : variants(c.polo(), "NAVY", List.of("S", "M", "L")))
            backend.orders().addLine(admin, poloOrder.id(), variant.id(), 120);

        // Current accounts: the sweatshirt order is invoiced and partly collected; the fabric supplier's invoice is partly paid.
        var sweatInvoice = backend.accounting().issueSalesInvoice(admin, "DEMO-INV-SWEAT", null, sweatOrder.id(), 1_000, "Payment within 30 days");
        backend.accounting().recordCollection(admin, "DEMO-COLLECT-1", customerId, "EFT-DEMO-0412", sweatInvoice.totalMinor() / 2 / 100 * 100, "Advance by bank transfer");
        var fabricInvoice = backend.accounting().recordPurchaseInvoice(admin, "DEMO-PINV-USD-01", "KT-2026-1187", fabrics.id(), 1_000, null);
        backend.accounting().recordPayment(admin, "DEMO-PAY-1", supplierId, "EFT-DEMO-0398", fabricInvoice.totalMinor() / 100 * 60, "First instalment");
    }

    private List<ProductVariant> variants(long productId, String colour, List<String> sizes) {
        var result = new ArrayList<ProductVariant>();
        for (var variant : backend.products().listVariants(admin, productId))
            if (variant.color().equals(colour) && sizes.contains(variant.size())) result.add(variant);
        return result;
    }
}
