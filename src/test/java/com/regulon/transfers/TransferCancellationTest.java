package com.regulon.transfers;

import com.regulon.common.domain.ErrorCode;
import com.regulon.security.domain.Role;
import com.regulon.support.BackendTest;
import com.regulon.transfers.domain.TransferStatus;
import org.junit.jupiter.api.Test;

import java.sql.DriverManager;

import static org.junit.jupiter.api.Assertions.*;

class TransferCancellationTest extends BackendTest {
    private record Setup(long material, long from, long to, long lot) { }

    private Setup setup() {
        var data = masterData();
        long to = backend.warehouses().create(admin, "W-2", "Second").id();
        long lot = backend.inventory().receipt(admin, key(), data.fabric(), data.warehouse(), "LOT-1", "R1", 100_000).id();
        return new Setup(data.fabric(), data.warehouse(), to, lot);
    }

    private long scalar(String sql) throws Exception {
        try (var c = DriverManager.getConnection("jdbc:sqlite:" + config.file()); var s = c.createStatement(); var r = s.executeQuery(sql)) {
            return r.getLong(1);
        }
    }

    private String text(String sql) throws Exception {
        try (var c = DriverManager.getConnection("jdbc:sqlite:" + config.file()); var s = c.createStatement(); var r = s.executeQuery(sql)) {
            return r.getString(1);
        }
    }

    @Test
    void inTransitCancelReturnsStockToTheSourceLot() throws Exception {
        var s = setup();
        var t = backend.transfers().create(admin, "TR-1", s.lot(), s.to(), 20_000);
        backend.transfers().dispatch(admin, t.id());
        assertEquals(80_000, scalar("SELECT physical_qty FROM stock_lots WHERE id=" + s.lot()));
        var cancelled = backend.transfers().cancel(admin, t.id(), "Wrong warehouse");
        assertEquals(TransferStatus.CANCELLED, cancelled.status());
        assertEquals(TransferStatus.CANCELLED, backend.transfers().get(admin, t.id()).status());
        assertEquals(TransferStatus.CANCELLED, backend.transfers().views(admin).getFirst().transfer().status());
        assertEquals(100_000, scalar("SELECT physical_qty FROM stock_lots WHERE id=" + s.lot()));
        assertEquals(1, scalar("SELECT count(*) FROM stock_lots WHERE warehouse_id=" + s.from()));
        assertEquals(0, scalar("SELECT count(*) FROM stock_lots WHERE warehouse_id=" + s.to()));
        assertEquals(1, scalar("SELECT count(*) FROM activity_events WHERE action='TRANSFER_CANCELLED'"));
    }

    @Test
    void cancelledTransferIsFinal() {
        var s = setup();
        var t = backend.transfers().create(admin, "TR-1", s.lot(), s.to(), 20_000);
        backend.transfers().dispatch(admin, t.id());
        backend.transfers().cancel(admin, t.id(), "Oops");
        assertEquals("Transfer is cancelled", fails(ErrorCode.BUSINESS_RULE, () -> backend.transfers().dispatch(admin, t.id())).getMessage());
        assertEquals("Transfer is cancelled", fails(ErrorCode.BUSINESS_RULE, () -> backend.transfers().receive(admin, t.id())).getMessage());
        fails(ErrorCode.DUPLICATE_OPERATION, () -> backend.transfers().cancel(admin, t.id(), "Again"));
        try (var c = DriverManager.getConnection("jdbc:sqlite:" + config.file()); var st = c.createStatement()) {
            var err = assertThrows(java.sql.SQLException.class,
                    () -> st.executeUpdate("UPDATE warehouse_transfers SET status='DRAFT', dispatched_by=NULL, dispatched_at=NULL WHERE id=" + t.id()));
            assertTrue(err.getMessage().contains("Transfer is cancelled"), err.getMessage());
            var immutable = assertThrows(java.sql.SQLException.class, () -> st.executeUpdate("DELETE FROM transfer_cancellations"));
            assertTrue(immutable.getMessage().contains("immutable"), immutable.getMessage());
        } catch (java.sql.SQLException e) { fail(e); }
    }

    @Test
    void draftCancelTouchesNoStock() throws Exception {
        var s = setup();
        var t = backend.transfers().create(admin, "TR-1", s.lot(), s.to(), 20_000);
        assertEquals(TransferStatus.CANCELLED, backend.transfers().cancel(admin, t.id(), "  Not needed ").status());
        assertEquals(100_000, scalar("SELECT physical_qty FROM stock_lots WHERE id=" + s.lot()));
        assertEquals(0, scalar("SELECT count(*) FROM stock_movements WHERE operation_key LIKE 'transfer-%'"));
        assertEquals("Not needed", text("SELECT reason FROM transfer_cancellations WHERE transfer_id=" + t.id()));
    }

    @Test
    void receivedTransferCannotBeCancelled() {
        var s = setup();
        var t = backend.transfers().create(admin, "TR-1", s.lot(), s.to(), 20_000, true);
        backend.transfers().receive(admin, t.id());
        assertEquals("A received transfer cannot be cancelled",
                fails(ErrorCode.BUSINESS_RULE, () -> backend.transfers().cancel(admin, t.id(), "Late")).getMessage());
    }

    @Test
    void reasonAndPermissionAreChecked() {
        var s = setup();
        var t = backend.transfers().create(admin, "TR-1", s.lot(), s.to(), 20_000);
        fails(ErrorCode.INVALID_INPUT, () -> backend.transfers().cancel(admin, t.id(), null));
        fails(ErrorCode.INVALID_INPUT, () -> backend.transfers().cancel(admin, t.id(), "   "));
        fails(ErrorCode.INVALID_INPUT, () -> backend.transfers().cancel(admin, t.id(), "x".repeat(501)));
        var viewer = user("viewer1", Role.VIEWER);
        fails(ErrorCode.AUTHORIZATION, () -> backend.transfers().cancel(viewer, t.id(), "No"));
        assertEquals(TransferStatus.DRAFT, backend.transfers().get(admin, t.id()).status());
    }
}
