package com.regulon.demo;

import com.regulon.Backend;
import com.regulon.inventory.domain.MaterialUnit;
import com.regulon.numbering.DocumentType;
import com.regulon.returns.domain.ReturnableItem;
import com.regulon.security.domain.Session;
import com.regulon.shipment.domain.Packing;
import com.regulon.transfers.domain.MovableLot;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.LinkedHashMap;

/**
 * Side processes of the demo: trims moving to the sewing floor and packing area, part of the Nordwear large tees at an
 * outside workshop, a Nordwear shipment on the road, customer returns at every stage and two seasonal collections.
 */
final class OperationsSeed {
    private final Backend backend;
    private final Session admin;

    private OperationsSeed(Backend backend, Session admin) { this.backend = backend; this.admin = admin; }

    static void seed(Backend backend, Session admin, TextileCatalogSeed.Catalog catalog, long teeId, long mainWarehouseId) {
        new OperationsSeed(backend, admin).run(catalog, teeId, mainWarehouseId);
    }

    private void run(TextileCatalogSeed.Catalog c, long teeId, long main) {
        transfers(c, main);
        workshop();
        shipmentOnTheRoad();
        returns(main);
        collections(c, teeId);
        // The first demo order was due today: its delivery counts as on time on the delivery screen.
        backend.orders().search(admin, "DEMO-SO-500", null, null, 1, 0).stream().findFirst()
                .ifPresent(o -> backend.fulfillment().scheduleOrder(admin, o.id(), LocalDate.now()));
    }

    /** Neck labels already on the sewing floor, care labels on their way, polybags waiting to be sent to packing. */
    private void transfers(TextileCatalogSeed.Catalog c, long main) {
        long sewingFloor = backend.warehouses().create(admin, "SEW-FLOOR", "Sewing floor store").id();
        long packing = backend.warehouses().create(admin, "PACK-AREA", "Packing area").id();
        var received = send(c.neckLabel(), main, sewingFloor, 800, true);
        if (received != null) backend.transfers().receive(admin, received);
        send(c.careLabel(), main, sewingFloor, 600, true);
        send(c.polybag(), main, packing, 400, false);
        // A polybag move sent to the wrong store and called back: the stock returned to its source lot.
        var recalled = send(c.polybag(), main, sewingFloor, 100, true);
        if (recalled != null) backend.transfers().cancel(admin, recalled, "Sent to the sewing floor by mistake; polybags belong in the packing area");
    }

    /** Sends whole pieces (or metres) of the largest lot of {@code material} in {@code from}; null when there is none. */
    private Long send(long material, long from, long to, long units, boolean dispatch) {
        var lot = backend.transfers().movableLots(admin).stream().filter(l -> l.materialId() == material && l.warehouseId() == from)
                .max(Comparator.comparingLong(MovableLot::available)).orElse(null);
        if (lot == null) return null;
        long quantity = Math.min(units * 1_000, lot.available() / 2 / 1_000 * 1_000);
        if (lot.unit() != MaterialUnit.PIECE) quantity = Math.min(units * 1_000, lot.available() / 2);
        if (quantity <= 0) return null;
        return backend.transfers().create(admin, null, lot.lotId(), to, quantity, dispatch).id();
    }

    /** Twenty of the Nordwear large tees still to sew go to an outside workshop: twelve sent (eight back), eight being arranged. */
    private void workshop() {
        long workshop = backend.suppliers().create(admin, "YILDIZ-ATOLYE", "Yıldız Konfeksiyon Atölyesi", "planlama@yildizkonfeksiyon.example", null).id();
        var tees = backend.subcontract().candidates(admin).stream()
                .filter(x -> x.orderNumber().equals("DEMO-SO-NORD-01") && x.size().equalsIgnoreCase("L") && x.available() >= 20).findFirst().orElse(null);
        if (tees == null) return;
        var today = LocalDate.now();
        var sent = backend.subcontract().start(admin, null, tees.sewingRecordId(), workshop, 12, today.plusDays(3), 12 * 1_450, true);
        backend.subcontract().receive(admin, "DEMO-WORKSHOP-RECEIPT-1", sent.id(), 8, 0);
        backend.subcontract().start(admin, null, tees.sewingRecordId(), workshop, 8, today.plusDays(5), 8 * 1_450, false);
    }

    /** Twenty more approved Nordwear tees leave today by road; the draft shipment and the rest stay for the demo. */
    private void shipmentOnTheRoad() {
        var ready = backend.shipments().overview(admin).ready().stream().filter(r -> r.orderNumber().equals("DEMO-SO-NORD-01") && r.unassigned() >= 30)
                .findFirst().orElse(null);
        if (ready == null) return;
        var stock = backend.shipments().shippable(admin, ready.orderId()).stream().filter(s -> s.suggested() >= 20).findFirst().orElse(null);
        if (stock == null) return;
        var items = new LinkedHashMap<Long, Long>(); items.put(stock.finishedStockId(), 20L);
        var shipment = backend.shipments().prepare(admin, backend.numbering().next(admin, DocumentType.SHIPMENT), ready.orderId(), items,
                new Packing(20, 7_400L, 6_500L, "Ekol Logistics", "EKL-2611-0457"));
        backend.shipments().post(admin, "DEMO-NORD-SHIP-POST", shipment.id());
        backend.fulfillment().configureDelivery(admin, shipment.id(), "Nordwear GmbH - Wareneingang", "Billbrookdeich 210, 22113 Hamburg, Germany",
                LocalDate.now());
    }

    /** Returns from the delivered DEMO-SHIP-480: one replaced, one in rework, one just received and one scrapped. */
    private void returns(long main) {
        var lines = backend.returns().returnable(admin).stream().filter(i -> i.shipmentNumber().equals("DEMO-SHIP-480")).toList();
        var medium = lines.stream().filter(i -> i.size().equalsIgnoreCase("M")).findFirst().orElse(null);
        var large = lines.stream().filter(i -> i.size().equalsIgnoreCase("L")).findFirst().orElse(null);
        if (medium == null || large == null) return;
        var shading = receive(medium, 6, "Colour shading between front and back panels");
        backend.returns().startRework(admin, shading, "Front panels re-cut from the same dye lot and re-sewn on line 1");
        backend.returns().resolve(admin, shading, false, "Rework complete; panels match under D65 light");
        var release = backend.returns().release(admin, shading, main, 5, 1, "One piece still shaded; five approved for replacement");
        backend.returns().dispatchReplacement(admin, release.id(), null, 5, "Demo Textile Customer - central warehouse",
                "Organize Sanayi Bolgesi, 3. Cadde No 12, Nilufer / Bursa");
        var seam = receive(large, 4, "Open side seam after first wash");
        backend.returns().startRework(admin, seam, "Side seams re-stitched with 4-thread overlock");
        receive(medium, 3, "Care label missing");
        var hole = receive(large, 2, "Hole near the hem");
        backend.returns().resolve(admin, hole, true, "Fabric damage; not repairable");
    }

    private long receive(ReturnableItem item, long pieces, String reason) {
        return backend.returns().receive(admin, null, item.shipmentItemId(), pieces, reason).id();
    }

    /** Summer essentials and autumn loungewear, linked to the demo product cards; the hoodie has no card yet. */
    private void collections(TextileCatalogSeed.Catalog c, long teeId) {
        var collections = backend.collections();
        long summer = collections.createCollection(admin, "SS27", "Summer Essentials", "Spring/Summer 2027").id();
        long autumn = collections.createCollection(admin, "AW26", "Autumn Loungewear", "Autumn/Winter 2026").id();
        collections.createModel(admin, "M-TEE-01", "Crew-neck tee", summer, teeId, "Single jersey 160 g/m², side seams, twin-needle hem, neck tape");
        collections.createModel(admin, "M-POLO-01", "Piqué polo", summer, c.polo(), "Piqué 220 g/m², 3-button placket, rib collar and cuffs");
        collections.createModel(admin, "M-SWEAT-01", "Crew-neck sweatshirt", autumn, c.sweat(), "3-thread fleece 300 g/m², rib cuffs and hem, raglan sleeve");
        collections.createModel(admin, "M-HOOD-01", "Hooded sweatshirt", autumn, null, "In development: lined hood, kangaroo pocket, flat drawcord");
    }
}
