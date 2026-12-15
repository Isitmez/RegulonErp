package com.regulon.inventory;

import com.regulon.common.domain.ErrorCode;
import com.regulon.inventory.domain.MaterialCategory;
import com.regulon.inventory.domain.MaterialSpec;
import com.regulon.materials.domain.BomComponentInput;
import com.regulon.purchasing.domain.ReceiptLineInput;
import com.regulon.support.BackendTest;
import org.junit.jupiter.api.Test;

import java.sql.DriverManager;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Lot shade at receipt, its immutability, transfers and the one-shade-per-order cutting rule. */
class ShadeTest extends BackendTest {

    private long lot(MasterData data, long warehouse, String lot, String roll, long quantity, String shade) {
        return backend.inventory().receipt(admin, key(), data.fabric(), warehouse, lot, roll, quantity, shade).id();
    }

    @Test
    void lotKeepsItsShadeFromReceipt() throws Exception {
        var data = masterData();
        var first = backend.inventory().receipt(admin, key(), data.fabric(), data.warehouse(), "DL-1", "R1", 10_000, " navy-2 ");
        assertEquals("NAVY-2", first.shade());
        // same shade (any case) or no shade adds to the lot; a different shade is refused
        assertEquals(first.id(), lot(data, data.warehouse(), "DL-1", "R1", 1_000, "Navy-2"));
        assertEquals(first.id(), lot(data, data.warehouse(), "DL-1", "R1", 1_000, null));
        assertEquals("NAVY-2", backend.inventory().receipt(admin, key(), data.fabric(), data.warehouse(), "DL-1", "R1", 1_000).shade());
        fails(ErrorCode.BUSINESS_RULE, () -> lot(data, data.warehouse(), "DL-1", "R1", 1_000, "NAVY-3"));
        // a lot received without a shade cannot get one later
        lot(data, data.warehouse(), "DL-2", "R1", 1_000, null);
        fails(ErrorCode.BUSINESS_RULE, () -> lot(data, data.warehouse(), "DL-2", "R1", 1_000, "NAVY-2"));
        fails(ErrorCode.INVALID_INPUT, () -> lot(data, data.warehouse(), "DL-3", "R1", 1_000, "x".repeat(41)));
        try (var c = DriverManager.getConnection("jdbc:sqlite:" + config.file()); var st = c.createStatement()) {
            var err = assertThrows(java.sql.SQLException.class, () -> st.executeUpdate("UPDATE stock_lot_shades SET shade='OTHER'"));
            assertTrue(err.getMessage().contains("immutable"), err.getMessage());
        }
    }

    @Test
    void purchaseReceiptRecordsShadeAndRefusesAClash() {
        var data = masterData();
        var purchase = backend.purchasing().create(admin, "PO-1", data.supplier());
        var line = backend.purchasing().addLine(admin, purchase.id(), data.fabric(), 50_000);
        backend.purchasing().placeOrder(admin, purchase.id());
        var receipt = backend.purchasing().receive(admin, purchase.id(), "RC-1", data.warehouse(),
                List.of(new ReceiptLineInput(line.id(), "DL-9", "R1", 20_000, "red")));
        assertEquals("RED", backend.inventory().lots(admin, data.warehouse(), 10, 0).getFirst().shade());
        assertNotNull(receipt);
        fails(ErrorCode.BUSINESS_RULE, () -> backend.purchasing().receive(admin, purchase.id(), "RC-2", data.warehouse(),
                List.of(new ReceiptLineInput(line.id(), "DL-9", "R1", 5_000, "blue"))));
        assertEquals(20_000, backend.purchasing().get(admin, purchase.id()).lines().getFirst().receivedQuantity(), "nothing was posted");
    }

    @Test
    void transferCarriesTheShadeAndCancellingKeepsIt() {
        var data = masterData();
        long second = backend.warehouses().create(admin, "W-2", "Second").id();
        long source = lot(data, data.warehouse(), "DL-1", "R1", 10_000, "A");
        var moved = backend.transfers().create(admin, "TR-1", source, second, 4_000, true);
        backend.transfers().receive(admin, moved.id());
        var target = backend.inventory().lots(admin, second, 10, 0).getFirst();
        assertEquals("A", target.shade());
        // the destination already holds DL-1/R1 in shade A: a lot with the same codes in another shade cannot be sent there
        long third = backend.warehouses().create(admin, "W-3", "Third").id();
        long clash = lot(data, third, "DL-1", "R1", 1_000, "B");
        fails(ErrorCode.BUSINESS_RULE, () -> backend.transfers().create(admin, "TR-2", clash, second, 500));
        fails(ErrorCode.BUSINESS_RULE, () -> backend.transfers().create(admin, "TR-3", source, third, 1_000, true));
        // a cancelled transfer returns to the same shaded source lot
        var road = backend.transfers().create(admin, "TR-4", source, backend.warehouses().create(admin, "W-4", "Fourth").id(), 1_000, true);
        backend.transfers().cancel(admin, road.id(), "Plan changed");
        var back = backend.inventory().lots(admin, data.warehouse(), 10, 0).getFirst();
        assertEquals(6_000, back.physicalQuantity());
        assertEquals("A", back.shade());
    }

    /** A started production of 10 units (1.5 m each) without stock, so the test decides which shaded lots exist. */
    private record Work(MasterData data, long production) { }

    private Work work() {
        var order = confirmedOrder(10);
        var data = order.data();
        var bom = backend.boms().createVersion(admin, data.variant(), "V1", List.of(new BomComponentInput(data.fabric(), 1_500)));
        var today = LocalDate.now();
        var production = backend.production().create(admin, "PR-1", order.line(), bom.id(), 10, today, today.plusDays(5));
        backend.production().start(admin, production.id());
        return new Work(data, production.id());
    }

    @Test
    void mixingShadesInOneOrderNeedsAnApprovedReason() {
        var w = work();
        long a = lot(w.data(), w.data().warehouse(), "DL-A", "R1", 10_000, "A");
        long b = lot(w.data(), w.data().warehouse(), "DL-B", "R1", 10_000, "B");
        long plain = lot(w.data(), w.data().warehouse(), "DL-C", "R1", 10_000, null);
        var cut1 = backend.cutting().create(admin, "CUT-1", w.production(), 5);
        var cut2 = backend.cutting().create(admin, "CUT-2", w.production(), 5);
        backend.cutting().allocate(admin, cut1.id(), a, 7_500);
        assertTrue(backend.cutting().shadeConflict(admin, cut2.id(), b).isPresent());
        assertTrue(backend.cutting().shadeConflict(admin, cut2.id(), plain).isEmpty(), "lots without a shade never conflict");
        var refused = fails(ErrorCode.BUSINESS_RULE, () -> backend.cutting().allocate(admin, cut2.id(), b, 7_500));
        assertTrue(refused.getMessage().contains("approve a mixed shade"), refused.getMessage());
        fails(ErrorCode.INVALID_INPUT, () -> backend.cutting().allocateMixedShade(admin, cut2.id(), b, 7_500, "  "));
        backend.cutting().allocateMixedShade(admin, cut2.id(), b, 7_500, "Customer accepted B for the second size band");
        var approvals = backend.cutting().shadeApprovals(admin, w.production());
        assertEquals(1, approvals.size());
        assertEquals("B", approvals.getFirst().shade());
        assertEquals("admin", approvals.getFirst().approvedBy());
    }

    @Test
    void databaseRefusesAMixedShadeWithoutApproval() throws Exception {
        var w = work();
        long a = lot(w.data(), w.data().warehouse(), "DL-A", "R1", 10_000, "A");
        long b = lot(w.data(), w.data().warehouse(), "DL-B", "R1", 10_000, "B");
        var cut1 = backend.cutting().create(admin, "CUT-1", w.production(), 5);
        var cut2 = backend.cutting().create(admin, "CUT-2", w.production(), 5);
        backend.cutting().allocate(admin, cut1.id(), a, 7_500);
        long reservation = backend.inventory().reserve(admin, key(), "TEST", b, 1_000).id();
        try (var c = DriverManager.getConnection("jdbc:sqlite:" + config.file()); var st = c.createStatement()) {
            var err = assertThrows(java.sql.SQLException.class, () -> st.executeUpdate(
                    "INSERT INTO cutting_allocations(cutting_record_id, lot_id, reservation_id, quantity) VALUES (" + cut2.id() + "," + b + "," + reservation + ",1000)"));
            assertTrue(err.getMessage().contains("Mixed shade requires an approval"), err.getMessage());
        }
    }

    @Test
    void automaticAllocationStaysInTheOrdersShade() {
        var w = work();
        long b = lot(w.data(), w.data().warehouse(), "DL-B", "R1", 20_000, "B"); // oldest, but another shade
        long a1 = lot(w.data(), w.data().warehouse(), "DL-A", "R1", 4_000, "A");
        long a2 = lot(w.data(), w.data().warehouse(), "DL-A", "R2", 5_000, "A");
        var cut1 = backend.cutting().create(admin, "CUT-1", w.production(), 4); // needs 6 m
        backend.cutting().allocate(admin, cut1.id(), a1, 4_000);
        var result = backend.cutting().autoAllocate(admin, cut1.id());
        assertTrue(result.shortages().isEmpty(), "the second A roll covers the rest");
        assertEquals(List.of(a1, a2), backend.cutting().get(admin, cut1.id()).allocations().stream().map(x -> x.lotId()).toList());
        // the next batch of the same order also stays in shade A: 3 m of A is left, 9 m are needed, B is not mixed in
        var cut2 = backend.cutting().create(admin, "CUT-2", w.production(), 6);
        var second = backend.cutting().autoAllocate(admin, cut2.id());
        assertEquals(6_000L, second.shortages().get(w.data().fabric()));
        assertEquals(List.of(a2), backend.cutting().get(admin, cut2.id()).allocations().stream().map(x -> x.lotId()).toList());
        assertEquals(20_000, backend.inventory().lots(admin, w.data().warehouse(), 10, 0).stream().filter(l -> l.id() == b).findFirst().orElseThrow().availableQuantity());
    }

    @Test
    void nonFabricMaterialsAreExempt() {
        var w = work();
        backend.materials().saveSpec(admin, new MaterialSpec(w.data().fabric(), MaterialCategory.TRIM, null, null, null, null, null, null, null, null, Map.of()));
        long a = lot(w.data(), w.data().warehouse(), "DL-A", "R1", 10_000, "A");
        long b = lot(w.data(), w.data().warehouse(), "DL-B", "R1", 10_000, "B");
        var cut1 = backend.cutting().create(admin, "CUT-1", w.production(), 5);
        var cut2 = backend.cutting().create(admin, "CUT-2", w.production(), 5);
        backend.cutting().allocate(admin, cut1.id(), a, 7_500);
        backend.cutting().allocate(admin, cut2.id(), b, 7_500);
        assertTrue(backend.cutting().shadeApprovals(admin, w.production()).isEmpty());
    }
}
