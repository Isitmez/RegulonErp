package com.regulon.infrastructure;

import com.regulon.Backend;
import com.regulon.accounting.domain.InvoiceKind;
import com.regulon.common.domain.RegulonException;
import com.regulon.cutting.domain.CuttingConsumptionInput;
import com.regulon.materials.domain.BomComponentInput;
import com.regulon.pricing.domain.PriceTier;
import com.regulon.pricing.domain.ProductPricing;
import com.regulon.routing.domain.Machine;
import com.regulon.routing.domain.RoutingStep;
import com.regulon.security.domain.Session;
import com.regulon.sewing.domain.Operator;
import com.regulon.support.BackendTest;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Two app windows (two Backend instances on one SQLite file) doing the same thing at the same moment: exactly one
 * wins, the other gets a business error, and the stored data stays consistent.
 */
class ConcurrencyTest extends BackendTest {

    /** Runs both actions at once and returns how many succeeded; any failure must be a RegulonException. */
    private int race(Callable<?> first, Callable<?> second) throws Exception {
        var start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var futures = new ArrayList<Future<Boolean>>();
            for (var action : List.of(first, second)) futures.add(pool.submit(() -> {
                start.await();
                try { action.call(); return true; } catch (RegulonException refused) { return false; }
            }));
            start.countDown();
            int wins = 0;
            for (var future : futures) if (future.get(60, TimeUnit.SECONDS)) wins++;
            return wins;
        } finally { pool.shutdownNow(); }
    }

    /** A second window: its own Backend (own connections) on the same database file, signed in as the same admin. */
    private record Window(Backend backend, Session session) { }

    private Window secondWindow() {
        var other = Backend.initialize(config);
        return new Window(other, other.auth().authenticate("admin", PASSWORD.clone()));
    }

    @Test
    void theSameOperationOnTheSameBundleIsPaidOnce() throws Exception {
        var order = confirmedOrder(20);
        var data = order.data();
        var bom = backend.boms().createVersion(admin, data.variant(), "V1", List.of(new BomComponentInput(data.fabric(), 1_500)));
        long lot = receiveFabric(data, 40_000, "R1");
        var production = backend.production().create(admin, "PR-1", order.line(), bom.id(), 20, LocalDate.now(), LocalDate.now().plusDays(5));
        backend.production().start(admin, production.id());
        backend.routing().saveRouting(admin, data.product(), List.of(new RoutingStep(null, "Join", Machine.OVERLOCK, 1_000),
                new RoutingStep(null, "Hem", Machine.COVERSTITCH, 500)));
        var cut = backend.cutting().create(admin, "CUT-1", production.id(), 20);
        var allocation = backend.cutting().allocate(admin, cut.id(), lot, 30_000);
        backend.cutting().complete(admin, key(), cut.id(), 20, List.of(new CuttingConsumptionInput(allocation.id(), 30_000, 0)));
        long line = backend.sewing().lines(admin).getFirst().id();
        backend.sewing().receiveAll(admin, line, List.of(cut.id()));
        backend.bundles().saveOperators(admin, List.of(new Operator(0, "OP-1", "One", line, true), new Operator(0, "OP-2", "Two", line, true)));
        String bundle = backend.bundles().createBundles(admin, cut.id(), 10).getFirst().bundleCode();
        var other = secondWindow();

        int wins = race(() -> backend.bundles().scan(admin, key(), "OP-1", bundle, 1, 0, null),
                () -> other.backend().bundles().scan(other.session(), key(), "OP-2", bundle, 1, 0, null));
        assertEquals(1, wins, "one operator gets the operation");
        assertEquals(1, backend.bundles().scans(admin, LocalDate.now()).size(), "one scan, paid once");
    }

    @Test
    void anOrderIsInvoicedOnceEvenFromTwoWindows() throws Exception {
        var data = masterData();
        backend.pricing().savePricing(admin, new ProductPricing(data.product(), "TRY", 0, 0, null, List.of(new PriceTier(1, 1_000))));
        var order = backend.orders().create(admin, "SO-1", data.customer());
        backend.orders().addLine(admin, order.id(), data.variant(), 10);
        backend.orders().confirm(admin, order.id());
        var other = secondWindow();

        int wins = race(() -> backend.accounting().issueSalesInvoice(admin, key(), null, order.id(), 2_000, null),
                () -> other.backend().accounting().issueSalesInvoice(other.session(), key(), null, order.id(), 2_000, null));
        assertEquals(1, wins);
        assertEquals(1, backend.accounting().invoices(admin, InvoiceKind.SALES).size());
        var account = backend.accounting().customerAccounts(admin).getFirst();
        assertEquals(12_000, account.invoicedMinor(), "the customer is billed once: 100.00 + 20 % VAT");
    }

    @Test
    void twoCuttersCannotTakeMoreFabricThanTheLotHas() throws Exception {
        var started = startedProduction(10);  // one lot with 10 × 1.5 m + 50 m
        var first = backend.cutting().create(admin, "CUT-1", started.production(), 5);
        var second = backend.cutting().create(admin, "CUT-2", started.production(), 5);
        long available = backend.inventory().lots(admin, started.order().data().warehouse(), 10, 0).getFirst().availableQuantity();
        long greedy = available * 2 / 3;      // each wants two thirds of the lot: both together would overdraw it
        var other = secondWindow();

        int wins = race(() -> backend.cutting().allocate(admin, first.id(), started.lot(), greedy),
                () -> other.backend().cutting().allocate(other.session(), second.id(), started.lot(), greedy));
        assertEquals(1, wins, "the second reservation finds too little stock");
        var lot = backend.inventory().lots(admin, started.order().data().warehouse(), 10, 0).getFirst();
        assertEquals(greedy, lot.reservedQuantity());
        assertTrue(lot.availableQuantity() >= 0);
    }
}
