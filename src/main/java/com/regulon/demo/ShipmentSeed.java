package com.regulon.demo;

import com.regulon.Backend;
import com.regulon.numbering.DocumentType;
import com.regulon.security.domain.Session;
import com.regulon.shipment.domain.Packing;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;

/** Delivery and packing for the demo shipment, and a Nordwear lot approved and put on a draft shipment. */
final class ShipmentSeed {
    private ShipmentSeed() { }

    static void seed(Backend backend, Session admin, long postedShipmentId) {
        var today = LocalDate.now();
        backend.fulfillment().configureDelivery(admin, postedShipmentId, "Demo Textile Customer - central warehouse",
                "Organize Sanayi Bolgesi, 3. Cadde No 12, Nilufer / Bursa", today);
        backend.shipments().savePacking(admin, postedShipmentId, new Packing(40, 132_000L, 118_500L, "Yurtici Kargo", "YK48021977"));
        backend.fulfillment().markDelivered(admin, postedShipmentId);

        // Nordwear: decide the audited 100 pieces (one broken stitch rejected) and ship 60 of them on a draft.
        var open = backend.quality().work(admin).open();
        if (open.isEmpty()) return;
        var inspection = open.getFirst().inspection();
        long broken = backend.quality().catalogue(admin, false).stream().filter(d -> d.code().equals("SEW-BROKEN")).findFirst().orElseThrow().id();
        backend.quality().recordInspection(admin, "DEMO-NORD-QC-DECISION", inspection.id(), 99, 1, Map.of(broken, 1L), null, null);
        long order = backend.production().board(admin).stream().filter(b -> b.production().id() == inspection.productionOrderId()).findFirst().orElseThrow().orderId();
        var stock = backend.shipments().shippable(admin, order).getFirst();
        var items = new LinkedHashMap<Long, Long>(); items.put(stock.finishedStockId(), 60L);
        var shipment = backend.shipments().prepare(admin, backend.numbering().next(admin, DocumentType.SHIPMENT), order, items,
                new Packing(30, 21_600L, 19_200L, "DHL Freight", null));
        backend.fulfillment().configureDelivery(admin, shipment.id(), "Nordwear GmbH - Wareneingang", "Billbrookdeich 210, 22113 Hamburg, Germany", today.plusDays(2));
    }
}
