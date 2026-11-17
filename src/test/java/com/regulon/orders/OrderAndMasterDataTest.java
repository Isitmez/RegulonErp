package com.regulon.orders;

import com.regulon.common.domain.ErrorCode;
import com.regulon.inventory.domain.MaterialUnit;
import com.regulon.orders.domain.OrderStatus;
import com.regulon.support.BackendTest;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Master data validation/uniqueness and the customer order lifecycle. */
class OrderAndMasterDataTest extends BackendTest {

    // ------------------------------------------------------------------ master data

    @Test
    void masterDataRoundTrips() {
        var data = masterData();
        var customer = backend.customers().update(admin, data.customer(), "C-1", "Renamed", "buyer@example.com", "+90 212 000 00 00");
        assertEquals("Renamed", backend.customers().get(admin, data.customer()).name());
        assertEquals("buyer@example.com", customer.email());
        assertEquals(1, backend.products().listVariants(admin, data.product()).size());
        assertEquals(MaterialUnit.METER, backend.materials().get(admin, data.fabric()).unit());
        assertEquals(1, backend.warehouses().list(admin, 10, 0).size());
    }

    @Test
    void codesMustBeUnique() {
        masterData();
        fails(ErrorCode.DUPLICATE_OPERATION, () -> backend.customers().create(admin, "C-1", "Copy", null, null));
        fails(ErrorCode.DUPLICATE_OPERATION, () -> backend.products().create(admin, "P-1", "Copy"));
        fails(ErrorCode.DUPLICATE_OPERATION, () -> backend.materials().create(admin, "F-1", "Copy", MaterialUnit.PIECE));
    }

    @Test
    void invalidInputIsRejected() {
        fails(ErrorCode.INVALID_INPUT, () -> backend.customers().create(admin, " ", "Blank code", null, null));
        fails(ErrorCode.INVALID_INPUT, () -> backend.customers().create(admin, "C-2", "Bad mail", "not-an-email", null));
        fails(ErrorCode.INVALID_INPUT, () -> backend.customers().get(admin, 0));
        fails(ErrorCode.NOT_FOUND, () -> backend.customers().get(admin, 999));
        fails(ErrorCode.INVALID_INPUT, () -> backend.customers().list(admin, 0, 0));
    }

    // ------------------------------------------------------------------ orders

    @Test
    void draftOrderCanBeEditedThenConfirmed() {
        var data = masterData();
        var order = backend.orders().create(admin, "SO-1", data.customer());
        assertEquals(OrderStatus.DRAFT, order.status());
        var line = backend.orders().addLine(admin, order.id(), data.variant(), 10);
        backend.orders().updateLine(admin, line.id(), 25);
        assertEquals(25, backend.orders().lines(admin, order.id()).getFirst().quantity());
        assertEquals(OrderStatus.CONFIRMED, backend.orders().confirm(admin, order.id()).status());
        var history = backend.orders().history(admin, order.id());
        assertEquals(OrderStatus.CONFIRMED, history.getLast().toStatus());
    }

    @Test
    void emptyOrderCannotBeConfirmed() {
        var data = masterData();
        var order = backend.orders().create(admin, "SO-1", data.customer());
        fails(ErrorCode.BUSINESS_RULE, () -> backend.orders().confirm(admin, order.id()));
    }

    @Test
    void confirmedOrderLinesAreFrozen() {
        var order = confirmedOrder(10);
        fails(ErrorCode.BUSINESS_RULE, () -> backend.orders().addLine(admin, order.order(), order.data().variant(), 5));
        fails(ErrorCode.BUSINESS_RULE, () -> backend.orders().updateLine(admin, order.line(), 5));
        fails(ErrorCode.BUSINESS_RULE, () -> backend.orders().removeLine(admin, order.line()));
        fails(ErrorCode.BUSINESS_RULE, () -> backend.orders().confirm(admin, order.order()));
    }

    @Test
    void confirmedOrderCanBeCancelledOnce() {
        var order = confirmedOrder(10);
        assertEquals(OrderStatus.CANCELLED, backend.orders().cancel(admin, order.order()).status());
        fails(ErrorCode.BUSINESS_RULE, () -> backend.orders().cancel(admin, order.order()));
    }

    @Test
    void quantitiesMustBePositive() {
        var data = masterData();
        var order = backend.orders().create(admin, "SO-1", data.customer());
        fails(ErrorCode.INVALID_INPUT, () -> backend.orders().addLine(admin, order.id(), data.variant(), 0));
        fails(ErrorCode.INVALID_INPUT, () -> backend.orders().addLine(admin, order.id(), data.variant(), -5));
    }

    @Test
    void searchFiltersByNumberAndStatus() {
        var data = masterData();
        backend.orders().create(admin, "SO-100", data.customer());
        var other = backend.orders().create(admin, "SO-200", data.customer());
        backend.orders().addLine(admin, other.id(), data.variant(), 1);
        backend.orders().confirm(admin, other.id());
        assertEquals(1, backend.orders().search(admin, "100", null, null, 10, 0).size());
        assertEquals("SO-200", backend.orders().search(admin, null, null, OrderStatus.CONFIRMED, 10, 0).getFirst().orderNumber());
        assertEquals(2, backend.orders().search(admin, null, data.customer(), null, 10, 0).size());
    }
}
