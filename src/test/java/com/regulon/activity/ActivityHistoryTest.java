package com.regulon.activity;

import com.regulon.activity.domain.ActivityEvent;
import com.regulon.common.domain.ErrorCode;
import com.regulon.security.domain.Role;
import com.regulon.support.BackendTest;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ActivityHistoryTest extends BackendTest {
    /** Events are stored with UTC time; day filters compare the UTC day. */
    private static final LocalDate TODAY = LocalDate.now(ZoneOffset.UTC);

    private List<ActivityEvent> all() { return backend.history().search(admin, null, null, null, null, null, 500, 0); }

    @Test
    void derivedEventsReadLikeSentences() {
        var data = masterData();
        backend.inventory().receipt(admin, key(), data.fabric(), data.warehouse(), "LOT", "R1", 12_500);
        var receipt = backend.history().search(admin, null, "Inventory", null, null, null, 10, 0).getFirst();
        assertEquals("RECEIPT", receipt.action()); assertEquals("LOT / R1", receipt.record()); assertEquals("F-1 · 12.5 m · W-1", receipt.detail());

        var order = backend.orders().create(admin, "SO-9", data.customer());
        backend.orders().addLine(admin, order.id(), data.variant(), 5);
        backend.orders().confirm(admin, order.id());
        var orders = backend.history().search(admin, "SO-9", "Orders", null, null, null, 10, 0);
        assertEquals("Status changed from draft", orders.getFirst().detail());
        assertEquals("Order created", orders.getLast().detail());
    }

    @Test
    void costingEventsNameTheWorkOrderAndAmount() {
        var started = startedProduction(10);
        backend.costing().estimate(admin, key(), started.production(), Map.of(started.order().data().fabric(), 1_000L), 2_500);
        var estimate = backend.history().search(admin, null, "Costing", null, null, null, 10, 0).getFirst();
        assertEquals("PR-1", estimate.record());
        assertEquals("Planned cost ₺175.00", estimate.detail(), "15 m × 10.00 + 25.00");
        assertFalse(backend.history().search(admin, "PR-1", "Costing", null, null, null, 10, 0).isEmpty(), "searchable by work order number");
    }

    @Test
    void filtersCombineTextModuleUserAndDays() {
        var data = masterData();
        backend.inventory().receipt(admin, key(), data.fabric(), data.warehouse(), "LOT", "R1", 1_000);
        var viewer = user("viewer", Role.VIEWER);
        assertFalse(backend.history().search(admin, null, null, "admin", TODAY, TODAY, 50, 0).isEmpty());
        assertTrue(backend.history().search(admin, null, null, "viewer", null, null, 50, 0).isEmpty());
        assertTrue(backend.history().search(admin, null, null, null, TODAY.plusDays(1), null, 50, 0).isEmpty());
        assertTrue(backend.history().search(admin, null, null, null, null, TODAY.minusDays(1), 50, 0).isEmpty());
        assertTrue(backend.history().search(admin, "f-1 · 1 m", "Inventory", null, null, null, 50, 0).size() >= 1, "case-insensitive text search");
        assertTrue(backend.history().users(viewer).containsAll(List.of("admin", "viewer")));
        fails(ErrorCode.INVALID_INPUT, () -> backend.history().search(admin, null, null, null, TODAY, TODAY.minusDays(1), 50, 0));
    }

    @Test
    void summaryCountsPerDayModuleAndUser() {
        var data = masterData();
        backend.inventory().receipt(admin, key(), data.fabric(), data.warehouse(), "LOT", "R1", 1_000);
        var summary = backend.history().summary(admin, TODAY.minusDays(6), TODAY);
        assertEquals(all().size(), summary.events());
        assertEquals(1, summary.users());
        assertEquals(7, summary.trend().size());
        assertEquals(summary.events(), summary.trend().stream().mapToLong(p -> p.events()).sum());
        assertEquals("admin", summary.people().getFirst().name());
        assertTrue(summary.modules().stream().anyMatch(m -> m.name().equals("Inventory")));
        assertNotNull(summary.latest());
        var allTime = backend.history().summary(admin, null, TODAY);
        assertEquals(TODAY, allTime.from(), "the chart starts at the first event's day");
        assertEquals(summary.events(), allTime.events());
        assertEquals(0, backend.history().summary(admin, TODAY.minusDays(30), TODAY.minusDays(20)).events());
    }
}
