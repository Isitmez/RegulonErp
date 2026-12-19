package com.regulon.support;

import com.regulon.Backend;
import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.common.infrastructure.database.DatabaseConfig;
import com.regulon.cutting.domain.CuttingConsumptionInput;
import com.regulon.inventory.domain.MaterialUnit;
import com.regulon.materials.domain.BomComponentInput;
import com.regulon.purchasing.domain.ReceiptLineInput;
import com.regulon.security.domain.Role;
import com.regulon.security.domain.Session;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Base class for characterization tests: every test gets a fresh PostgreSQL workspace (its own schema; see TestDatabase), a temporary folder for files,
 * an administrator session and helpers that drive the backend only through its public services.
 */
public abstract class BackendTest {
    protected static final char[] PASSWORD = "correct horse battery".toCharArray();

    @TempDir protected Path folder;
    protected DatabaseConfig config;
    protected Backend backend;
    protected Session admin;

    @BeforeEach
    void openWorkspace() {
        config = TestDatabase.fresh();
        backend = Backend.initialize(config);
        backend.auth().bootstrapAdmin("admin", PASSWORD.clone());
        admin = backend.auth().authenticate("admin", PASSWORD.clone());
    }

    @AfterEach
    void closeWorkspace() {
        try { backend.auth().logout(admin); } catch (RuntimeException ignored) { /* session may be invalidated by the test */ }
        TestDatabase.drop(config);
    }

    // ------------------------------------------------------------------ assertions

    /** Asserts the call fails with a {@link RegulonException} of the given code and returns it for further checks. */
    protected static RegulonException fails(ErrorCode code, Executable call) {
        var failure = assertThrows(RegulonException.class, call);
        assertEquals(code, failure.code(), () -> "Unexpected error code; message: " + failure.getMessage() + "; cause: " + failure.getCause());
        return failure;
    }

    protected static String key() { return UUID.randomUUID().toString(); }

    // ------------------------------------------------------------------ users

    protected Session user(String name, Role... roles) {
        backend.auth().createUser(admin, name, PASSWORD.clone(), Set.of(roles));
        return backend.auth().authenticate(name, PASSWORD.clone());
    }

    // ------------------------------------------------------------------ scenario builder

    /** Master data shared by most scenarios: one customer, product with one variant, fabric, warehouse, supplier. */
    protected record MasterData(long customer, long product, long variant, long fabric, long warehouse, long supplier) { }

    protected MasterData masterData() {
        var customer = backend.customers().create(admin, "C-1", "Customer One", null, null);
        var product = backend.products().create(admin, "P-1", "Shirt");
        var variant = backend.products().createVariant(admin, product.id(), "P-1-M", "M", "BLUE");
        var fabric = backend.materials().create(admin, "F-1", "Fabric", MaterialUnit.METER);
        var warehouse = backend.warehouses().create(admin, "W-1", "Main");
        var supplier = backend.suppliers().create(admin, "S-1", "Supplier", null, null);
        return new MasterData(customer.id(), product.id(), variant.id(), fabric.id(), warehouse.id(), supplier.id());
    }

    /** A confirmed order with one line of {@code quantity} units. */
    protected record ConfirmedOrder(MasterData data, long order, long line) { }

    protected ConfirmedOrder confirmedOrder(long quantity) {
        var data = masterData();
        var order = backend.orders().create(admin, "SO-1", data.customer());
        var line = backend.orders().addLine(admin, order.id(), data.variant(), quantity);
        backend.orders().confirm(admin, order.id());
        return new ConfirmedOrder(data, order.id(), line.id());
    }

    /** Receives {@code quantity} (thousandths of a metre) of fabric through a placed purchase order; returns the lot id. */
    protected long receiveFabric(MasterData data, long quantity, String roll) {
        var purchase = backend.purchasing().create(admin, "PO-" + roll, data.supplier());
        var line = backend.purchasing().addLine(admin, purchase.id(), data.fabric(), quantity);
        backend.purchasing().placeOrder(admin, purchase.id());
        var receipt = backend.purchasing().receive(admin, purchase.id(), "RC-" + roll, data.warehouse(),
                List.of(new ReceiptLineInput(line.id(), "LOT", roll, quantity)));
        return receipt.lines().getFirst().lotId();
    }

    /** A started production of {@code quantity} units (1.5 m fabric each) with enough fabric in one received lot. */
    protected record StartedProduction(ConfirmedOrder order, long bom, long production, long lot) { }

    protected StartedProduction startedProduction(long quantity) {
        var order = confirmedOrder(quantity);
        var data = order.data();
        var bom = backend.boms().createVersion(admin, data.variant(), "V1", List.of(new BomComponentInput(data.fabric(), 1_500)));
        long lot = receiveFabric(data, quantity * 1_500 + 50_000, "R1");
        var today = LocalDate.now();
        var production = backend.production().create(admin, "PR-1", order.line(), bom.id(), quantity, today, today.plusDays(5));
        backend.production().start(admin, production.id());
        return new StartedProduction(order, bom.id(), production.id(), lot);
    }

    /** Cut and sewn production: returns the sewing record id (all units completed, none rejected). */
    protected record SewnProduction(StartedProduction started, long cutting, long sewing) { }

    protected SewnProduction sewnProduction(long quantity) {
        var started = startedProduction(quantity);
        var cut = backend.cutting().create(admin, "CUT-1", started.production(), quantity);
        long gross = quantity * 1_500;
        var allocation = backend.cutting().allocate(admin, cut.id(), started.lot(), gross);
        backend.cutting().complete(admin, key(), cut.id(), quantity, List.of(new CuttingConsumptionInput(allocation.id(), gross, 0)));
        var sew = backend.sewing().receive(admin, "SEW-1", cut.id(), quantity);
        backend.sewing().recordProgress(admin, key(), sew.id(), quantity, 0, null);
        return new SewnProduction(started, cut.id(), sew.id());
    }

    protected Map<Long, Long> rate(long material, long minorPerMetre) { return Map.of(material, minorPerMetre); }
}
