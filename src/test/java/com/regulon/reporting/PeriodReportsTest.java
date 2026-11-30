package com.regulon.reporting;

import com.regulon.common.domain.ErrorCode;
import com.regulon.materials.domain.BomComponentInput;
import com.regulon.pricing.domain.PriceTier;
import com.regulon.pricing.domain.ProductPricing;
import com.regulon.reporting.domain.ReportPeriods;
import com.regulon.security.domain.Role;
import com.regulon.support.BackendTest;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class PeriodReportsTest extends BackendTest {
    private static final LocalDate TODAY = LocalDate.now();

    @Test
    void periodsSplitIntoDaysWeeksOrMonths() {
        assertEquals(7, ReportPeriods.buckets(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 7)).size());
        var weeks = ReportPeriods.buckets(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30)); // 1 Nov 2026 is a Sunday
        assertEquals(6, weeks.size());
        assertEquals(LocalDate.of(2026, 11, 2), weeks.get(1).start()); assertEquals(LocalDate.of(2026, 11, 8), weeks.get(1).end());
        assertEquals(12, ReportPeriods.buckets(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31)).size());
        assertEquals(1, ReportPeriods.index(weeks, LocalDate.of(2026, 11, 5)));
        assertEquals(-1, ReportPeriods.index(weeks, LocalDate.of(2026, 12, 5)));
    }

    @Test
    void salesReportSumsConfirmedOrdersPerCustomerAndProduct() {
        var data = masterData();
        backend.pricing().savePricing(admin, new ProductPricing(data.product(), "TRY", 0, 0, null, List.of(new PriceTier(1, 15_000))));
        backend.boms().createVersion(admin, data.variant(), "V1", List.of(new BomComponentInput(data.fabric(), 1_500)));
        backend.pricing().setMaterialCost(admin, data.fabric(), 1_000);
        long other = backend.customers().create(admin, "C-2", "Second Brand", null, null).id();
        for (var entry : List.of(Map.entry(data.customer(), 100L), Map.entry(other, 50L))) {
            var order = backend.orders().create(admin, "SO-" + entry.getValue(), entry.getKey());
            backend.orders().addLine(admin, order.id(), data.variant(), entry.getValue());
            backend.orders().confirm(admin, order.id());
        }
        var draft = backend.orders().create(admin, "SO-DRAFT", other);
        backend.orders().addLine(admin, draft.id(), data.variant(), 10);

        var report = backend.pricing().salesReport(admin, TODAY.minusDays(6), TODAY);
        assertEquals(2, report.orders()); assertEquals(150, report.pieces());
        assertEquals(2_250_000, report.revenueMinor()); assertEquals(1_125_000, report.averageOrderMinor());
        assertEquals(9_000, report.marginBp(), "150.00 price, 15.00 fabric cost");
        assertEquals(1, report.drafts()); assertEquals(150_000, report.pipelineMinor());
        assertEquals(7, report.trend().size());
        assertEquals(2_250_000, report.trend().stream().mapToLong(p -> p.revenueMinor()).sum()); assertEquals(2, report.trend().stream().mapToInt(p -> p.orders()).sum());
        assertEquals(List.of("Customer One", "Second Brand"), report.customers().stream().map(c -> c.name()).toList());
        assertEquals(1_500_000, report.customers().getFirst().revenueMinor());
        assertEquals("P-1", report.products().getFirst().code()); assertEquals(150, report.products().getFirst().pieces());
        assertEquals(0, backend.pricing().salesReport(admin, TODAY.minusDays(40), TODAY.minusDays(10)).orders());
        fails(ErrorCode.INVALID_INPUT, () -> backend.pricing().salesReport(admin, TODAY, TODAY.minusDays(1)));
    }

    @Test
    void operationsReportCountsTheShopFloorAndOnTimeDispatch() {
        var sewn = sewnProduction(100);
        var data = sewn.started().order().data();
        long order = sewn.started().order().order();
        backend.fulfillment().scheduleOrder(admin, order, TODAY.minusDays(1));
        var inspection = backend.quality().createInspection(admin, "QC-1", sewn.sewing(), data.warehouse(), 100);
        backend.quality().decide(admin, key(), inspection.id(), 95, 5, "Holes");
        var shipment = backend.shipments().create(admin, "SHP-1", order);
        for (var stock : backend.shipments().availableStock(admin, order)) backend.shipments().addItem(admin, shipment.id(), stock.id(), stock.availableQuantity());
        backend.shipments().post(admin, key(), shipment.id());

        var report = backend.reports().operationsReport(admin, TODAY.minusDays(6), TODAY);
        assertEquals(100, report.cut()); assertEquals(100, report.sewn()); assertEquals(95, report.approved()); assertEquals(5, report.qualityRejected());
        assertEquals(9_500, report.firstPassYieldBp()); assertEquals(0, report.wasteBp());
        assertEquals(95, report.shipped()); assertEquals(0, report.shipmentsOnTime()); assertEquals(1, report.shipmentsLate()); assertEquals(0, report.onTimeBp());
        assertEquals(1, report.late().getFirst().daysLate());
        assertEquals(100, report.trend().stream().mapToLong(p -> p.cut()).sum()); assertEquals(95, report.trend().stream().mapToLong(p -> p.shipped()).sum());
        assertEquals("P-1", report.products().getFirst().code()); assertEquals(5, report.products().getFirst().rejected());
    }

    @Test
    void inventoryReportValuesStockFlowsAndIdleLots() {
        var data = masterData();
        backend.pricing().setMaterialCost(admin, data.fabric(), 1_000);
        long lot = backend.inventory().receipt(admin, key(), data.fabric(), data.warehouse(), "LOT", "R1", 100_000).id();
        backend.inventory().consume(admin, key(), lot, 10_000);
        var count = backend.stockControl().startCount(admin, data.warehouse(), null);
        backend.stockControl().saveCounts(admin, count.id(), Map.of(lot, 89_000L));
        backend.stockControl().postCount(admin, count.id());
        long store = backend.warehouses().create(admin, "CUST", "Customer fabric").id();
        backend.warehouses().setOwner(admin, store, data.customer());
        backend.inventory().receipt(admin, key(), data.fabric(), store, "C-LOT", "R1", 40_000);

        var report = backend.reports().inventoryReport(admin, TODAY.minusDays(29), TODAY, 60);
        assertEquals(89_000, report.stockValueMinor(), "89 m × 10.00; customer fabric is not valued");
        assertEquals("Uncategorised", report.categories().getFirst().name());
        var flow = report.flows().getFirst();
        assertEquals(100_000, flow.received()); assertEquals(10_000, flow.consumed()); assertEquals(-1_000, flow.adjusted());
        assertEquals(100_000, report.receivedValueMinor()); assertEquals(10_000, report.consumedValueMinor()); assertEquals(-1_000, report.countAdjustmentMinor());
        assertTrue(report.slow().isEmpty(), "everything moved today");
        fails(ErrorCode.INVALID_INPUT, () -> backend.reports().inventoryReport(admin, TODAY, TODAY, 0));
    }

    @Test
    void lotUsageFindsWhereARollWent() {
        sewnProduction(100);
        var usage = backend.reports().lotUsage(admin, "r1");
        assertEquals(1, usage.size());
        var row = usage.getFirst();
        assertEquals("LOT", row.lotCode()); assertEquals("PR-1", row.productionNumber()); assertEquals("SO-1", row.orderNumber());
        assertEquals("Customer One", row.customer()); assertEquals(150_000, row.gross()); assertNotNull(row.cutAt());
        assertTrue(backend.reports().lotUsage(admin, "NOPE").isEmpty());
        assertEquals(1, backend.reports().lotUsage(admin, "  ").size());
        assertEquals(1, backend.reports().lotUsage(user("viewer", Role.VIEWER), "PR-1").size());
    }
}
