package com.regulon.inventory;

import com.regulon.common.domain.ErrorCode;
import com.regulon.purchasing.domain.PurchaseStatus;
import com.regulon.purchasing.domain.ReceiptLineInput;
import com.regulon.support.BackendTest;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Stock ledger (receipts, consumption, reservations, idempotency), warehouse transfers and purchasing. */
class InventoryAndPurchasingTest extends BackendTest {

    // ------------------------------------------------------------------ stock ledger

    @Test
    void receiptConsumptionAndBalance() {
        var data = masterData();
        var lot = backend.inventory().receipt(admin, key(), data.fabric(), data.warehouse(), "LOT-1", "ROLL-1", 100_000);
        backend.inventory().consume(admin, key(), lot.id(), 30_000);
        var balance = backend.inventory().balance(admin, data.fabric(), data.warehouse());
        assertEquals(70_000, balance.physicalQuantity());
        assertEquals(0, balance.reservedQuantity());
        assertEquals(2, backend.inventory().history(admin, lot.id()).size());
    }

    @Test
    void cannotConsumeMoreThanAvailable() {
        var data = masterData();
        var lot = backend.inventory().receipt(admin, key(), data.fabric(), data.warehouse(), "LOT-1", "ROLL-1", 10_000);
        fails(ErrorCode.BUSINESS_RULE, () -> backend.inventory().consume(admin, key(), lot.id(), 10_001));
        assertEquals(10_000, backend.inventory().getLot(admin, lot.id()).physicalQuantity());
    }

    @Test
    void operationKeysMakePostingsIdempotent() {
        var data = masterData();
        String receipt = key();
        backend.inventory().receipt(admin, receipt, data.fabric(), data.warehouse(), "LOT-1", "ROLL-1", 10_000);
        fails(ErrorCode.DUPLICATE_OPERATION, () -> backend.inventory().receipt(admin, receipt, data.fabric(), data.warehouse(), "LOT-2", "ROLL-2", 10_000));
        assertEquals(10_000, backend.inventory().balance(admin, data.fabric(), data.warehouse()).physicalQuantity());
    }

    @Test
    void reservationsHoldAndReleaseStock() {
        var data = masterData();
        var lot = backend.inventory().receipt(admin, key(), data.fabric(), data.warehouse(), "LOT-1", "ROLL-1", 50_000);
        var reservation = backend.inventory().reserve(admin, key(), "TEST", lot.id(), 20_000);
        assertEquals(20_000, backend.inventory().balance(admin, data.fabric(), data.warehouse()).reservedQuantity());
        fails(ErrorCode.BUSINESS_RULE, () -> backend.inventory().consume(admin, key(), lot.id(), 40_000)); // only 30 m unreserved
        backend.inventory().release(admin, key(), reservation.id(), 5_000);
        backend.inventory().consumeReserved(admin, key(), reservation.id(), 15_000);
        var balance = backend.inventory().balance(admin, data.fabric(), data.warehouse());
        assertEquals(35_000, balance.physicalQuantity());
        assertEquals(0, balance.reservedQuantity());
    }

    @Test
    void lowStockReportsBalancesUnderThreshold() {
        var data = masterData();
        backend.inventory().receipt(admin, key(), data.fabric(), data.warehouse(), "LOT-1", "ROLL-1", 5_000);
        assertEquals(1, backend.inventory().lowStock(admin, data.warehouse(), 10_000).size());
        assertTrue(backend.inventory().lowStock(admin, data.warehouse(), 1_000).isEmpty());
    }

    // ------------------------------------------------------------------ transfers

    @Test
    void transferMovesStockBetweenWarehouses() {
        var data = masterData();
        var second = backend.warehouses().create(admin, "W-2", "Second");
        var lot = backend.inventory().receipt(admin, key(), data.fabric(), data.warehouse(), "LOT-1", "ROLL-1", 40_000);
        var transfer = backend.transfers().create(admin, "TR-1", lot.id(), second.id(), 15_000);
        backend.transfers().dispatch(admin, transfer.id());
        assertEquals(25_000, backend.inventory().balance(admin, data.fabric(), data.warehouse()).physicalQuantity());
        backend.transfers().receive(admin, transfer.id());
        assertEquals(15_000, backend.inventory().balance(admin, data.fabric(), second.id()).physicalQuantity());
        fails(ErrorCode.DUPLICATE_OPERATION, () -> backend.transfers().receive(admin, transfer.id()));
        assertEquals(1, backend.transfers().list(admin, 10, 0).size());
    }

    @Test
    void transferCannotExceedLotOrTargetSameWarehouse() {
        var data = masterData();
        var lot = backend.inventory().receipt(admin, key(), data.fabric(), data.warehouse(), "LOT-1", "ROLL-1", 10_000);
        var second = backend.warehouses().create(admin, "W-2", "Second");
        fails(ErrorCode.BUSINESS_RULE, () -> backend.transfers().create(admin, "TR-1", lot.id(), second.id(), 20_000));
        fails(ErrorCode.BUSINESS_RULE, () -> backend.transfers().create(admin, "TR-2", lot.id(), data.warehouse(), 1_000));
    }

    // ------------------------------------------------------------------ purchasing

    @Test
    void purchaseIsReceivedInParts() {
        var data = masterData();
        var purchase = backend.purchasing().create(admin, "PO-1", data.supplier());
        var line = backend.purchasing().addLine(admin, purchase.id(), data.fabric(), 100_000);
        assertEquals(PurchaseStatus.ORDERED, backend.purchasing().placeOrder(admin, purchase.id()).status());
        backend.purchasing().receive(admin, purchase.id(), "RC-1", data.warehouse(), List.of(new ReceiptLineInput(line.id(), "LOT", "R1", 40_000)));
        assertEquals(PurchaseStatus.PARTIALLY_RECEIVED, backend.purchasing().get(admin, purchase.id()).status());
        backend.purchasing().receive(admin, purchase.id(), "RC-2", data.warehouse(), List.of(new ReceiptLineInput(line.id(), "LOT", "R2", 60_000)));
        assertEquals(PurchaseStatus.RECEIVED, backend.purchasing().get(admin, purchase.id()).status());
        assertEquals(100_000, backend.inventory().balance(admin, data.fabric(), data.warehouse()).physicalQuantity());
    }

    @Test
    void receivingIsGuarded() {
        var data = masterData();
        var purchase = backend.purchasing().create(admin, "PO-1", data.supplier());
        var line = backend.purchasing().addLine(admin, purchase.id(), data.fabric(), 10_000);
        var input = List.of(new ReceiptLineInput(line.id(), "LOT", "R1", 5_000));
        fails(ErrorCode.BUSINESS_RULE, () -> backend.purchasing().receive(admin, purchase.id(), "RC-0", data.warehouse(), input)); // still a draft
        backend.purchasing().placeOrder(admin, purchase.id());
        fails(ErrorCode.BUSINESS_RULE, () -> backend.purchasing().receive(admin, purchase.id(), "RC-1", data.warehouse(),
                List.of(new ReceiptLineInput(line.id(), "LOT", "R1", 10_001))));
        backend.purchasing().receive(admin, purchase.id(), "RC-2", data.warehouse(), input);
        fails(ErrorCode.DUPLICATE_OPERATION, () -> backend.purchasing().receive(admin, purchase.id(), "RC-2", data.warehouse(),
                List.of(new ReceiptLineInput(line.id(), "LOT", "R9", 1_000))));
    }

    @Test
    void emptyPurchaseCannotBePlacedAndDraftCanBeCancelled() {
        var data = masterData();
        var purchase = backend.purchasing().create(admin, "PO-1", data.supplier());
        fails(ErrorCode.BUSINESS_RULE, () -> backend.purchasing().placeOrder(admin, purchase.id()));
        assertEquals(PurchaseStatus.CANCELLED, backend.purchasing().cancel(admin, purchase.id()).status());
    }
}
