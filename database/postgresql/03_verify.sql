-- =====================================================================
-- REGULON ERP - veri tutarlilik kontrolleri
-- Her satir bir is kuralini kontrol eder; "ihlal" sutunu 0 olmalidir.
-- =====================================================================
WITH checks(kontrol, ihlal) AS (
    SELECT 'Lot fiziksel/rezerve bakiyesi = stok hareketleri toplami',
           count(*) FROM stock_lots l
           LEFT JOIN (SELECT lot_id, sum(physical_delta) p, sum(reserved_delta) r FROM stock_movements GROUP BY lot_id) m
                  ON m.lot_id = l.id
           WHERE l.physical_qty <> COALESCE(m.p, 0) OR l.reserved_qty <> COALESCE(m.r, 0)
    UNION ALL
    SELECT 'Rezervasyon kalan miktari = rezerve - kapatilan hareketler',
           count(*) FROM stock_reservations r
           LEFT JOIN (SELECT reservation_id, sum(quantity) FILTER (WHERE kind <> 'RESERVE') s FROM stock_movements
                      WHERE reservation_id IS NOT NULL GROUP BY reservation_id) m ON m.reservation_id = r.id
           WHERE r.remaining_qty <> r.quantity - COALESCE(m.s, 0)
    UNION ALL
    SELECT 'Kesim tahsisi: lot malzemesi uretim BOM snapshotinda, rezervasyon ayni lot/miktar',
           count(*) FROM cutting_allocations a
           JOIN cutting_records c ON c.id = a.cutting_record_id
           JOIN stock_lots l ON l.id = a.lot_id
           JOIN stock_reservations r ON r.id = a.reservation_id
           WHERE r.lot_id <> a.lot_id OR r.quantity <> a.quantity
              OR NOT EXISTS (SELECT 1 FROM production_materials pm
                             WHERE pm.production_order_id = c.production_order_id AND pm.material_id = l.material_id)
    UNION ALL
    SELECT 'Tamamlanan kesim: net tuketim = BOM birim miktari x kesilen adet',
           count(*) FROM (
               SELECT c.id, pm.material_id, pm.quantity_per_unit * c.completed_qty AS beklenen,
                      COALESCE(sum(cc.gross_qty - cc.waste_qty), 0) AS gercek
               FROM cutting_records c
               JOIN production_materials pm ON pm.production_order_id = c.production_order_id
               LEFT JOIN cutting_allocations a ON a.cutting_record_id = c.id
               LEFT JOIN stock_lots l ON l.id = a.lot_id AND l.material_id = pm.material_id
               LEFT JOIN cutting_consumptions cc ON cc.allocation_id = a.id AND l.id IS NOT NULL
               WHERE c.status = 'COMPLETED'
               GROUP BY c.id, pm.material_id, pm.quantity_per_unit, c.completed_qty) x
           WHERE beklenen <> gercek
    UNION ALL
    SELECT 'Kesim plani <= uretim miktari',
           count(*) FROM (SELECT p.id FROM production_orders p JOIN cutting_records c ON c.production_order_id = p.id
                          WHERE c.status <> 'CANCELLED' GROUP BY p.id, p.quantity HAVING sum(c.planned_qty) > p.quantity) x
    UNION ALL
    SELECT 'Uretim emirleri toplami <= siparis satiri miktari',
           count(*) FROM (SELECT l.id FROM order_lines l JOIN production_orders p ON p.order_line_id = l.id
                          WHERE p.status <> 'CANCELLED' GROUP BY l.id, l.quantity HAVING sum(p.quantity) > l.quantity) x
    UNION ALL
    SELECT 'Dikim kaydi tamamlanan/fire = dikim ilerleme toplami',
           count(*) FROM sewing_records s
           LEFT JOIN (SELECT sewing_record_id, sum(completed_qty) c, sum(rejected_qty) r FROM sewing_progress GROUP BY 1) p
                  ON p.sewing_record_id = s.id
           WHERE s.completed_qty <> COALESCE(p.c, 0) OR s.rejected_qty <> COALESCE(p.r, 0)
    UNION ALL
    SELECT 'Dikime giden <= tamamlanan kesim',
           count(*) FROM (SELECT c.id FROM cutting_records c JOIN sewing_records s ON s.cutting_record_id = c.id
                          GROUP BY c.id, c.completed_qty HAVING sum(s.received_qty) > c.completed_qty) x
    UNION ALL
    SELECT 'Kalite muayene kabul/red = karar toplami',
           count(*) FROM quality_inspections i
           LEFT JOIN (SELECT inspection_id, sum(accepted_qty) a, sum(rejected_qty) r FROM quality_decisions GROUP BY 1) d
                  ON d.inspection_id = i.id
           WHERE i.accepted_qty <> COALESCE(d.a, 0) OR i.rejected_qty <> COALESCE(d.r, 0)
    UNION ALL
    SELECT 'Muayene edilen <= saglam dikim',
           count(*) FROM (SELECT s.id FROM sewing_records s JOIN quality_inspections i ON i.sewing_record_id = s.id
                          GROUP BY s.id, s.completed_qty HAVING sum(i.inspected_qty) > s.completed_qty) x
    UNION ALL
    SELECT 'Mamul stok onay/sevk = mamul hareketleri',
           count(*) FROM finished_stock f
           LEFT JOIN (SELECT finished_stock_id,
                             sum(quantity) FILTER (WHERE kind = 'APPROVAL') a,
                             sum(quantity) FILTER (WHERE kind = 'SHIPMENT') s
                      FROM finished_goods_movements GROUP BY 1) m ON m.finished_stock_id = f.id
           WHERE f.approved_qty <> COALESCE(m.a, 0) OR f.shipped_qty <> COALESCE(m.s, 0)
    UNION ALL
    SELECT 'Onaylanan mamul = kalite kabul toplami (uretim bazinda)',
           count(*) FROM (SELECT p.id, COALESCE((SELECT sum(approved_qty) FROM finished_stock f WHERE f.production_order_id = p.id), 0) fs,
                                 COALESCE((SELECT sum(accepted_qty) FROM quality_inspections i WHERE i.production_order_id = p.id), 0) qi
                          FROM production_orders p) x WHERE fs <> qi
    UNION ALL
    SELECT 'Kayitli sevkiyatlar: sevk edilen = sevk kalemleri (POSTED)',
           count(*) FROM finished_stock f
           LEFT JOIN (SELECT i.finished_stock_id, sum(i.quantity) q FROM shipment_items i
                      JOIN shipments s ON s.id = i.shipment_id AND s.status = 'POSTED' GROUP BY 1) x ON x.finished_stock_id = f.id
           WHERE f.shipped_qty <> COALESCE(x.q, 0)
    UNION ALL
    SELECT 'FULFILLED siparislerde her satir tam sevk edilmis',
           count(*) FROM customer_orders o JOIN order_lines l ON l.order_id = o.id
           WHERE o.status = 'FULFILLED' AND l.quantity <> COALESCE((
               SELECT sum(f.shipped_qty) FROM finished_stock f JOIN production_orders p ON p.id = f.production_order_id
               WHERE p.order_line_id = l.id), 0)
    UNION ALL
    SELECT 'PARTIALLY_FULFILLED siparislerde sevk var ama eksik',
           count(*) FROM customer_orders o
           WHERE o.status = 'PARTIALLY_FULFILLED' AND NOT EXISTS (
               SELECT 1 FROM shipments s WHERE s.order_id = o.id AND s.status = 'POSTED')
    UNION ALL
    SELECT 'IN_PRODUCTION+ siparislerde baslamis uretim var',
           count(*) FROM customer_orders o
           WHERE o.status IN ('IN_PRODUCTION','PARTIALLY_FULFILLED','FULFILLED') AND NOT EXISTS (
               SELECT 1 FROM order_lines l JOIN production_orders p ON p.order_line_id = l.id
               WHERE l.order_id = o.id AND p.status NOT IN ('PLANNED','CANCELLED'))
    UNION ALL
    SELECT 'Siparis durumu = son durum gecmisi kaydi',
           count(*) FROM customer_orders o
           WHERE o.status <> (SELECT h.to_status FROM order_history h WHERE h.order_id = o.id ORDER BY h.id DESC LIMIT 1)
    UNION ALL
    SELECT 'Uretim durumu = son uretim gecmisi kaydi',
           count(*) FROM production_orders p
           WHERE p.status <> (SELECT h.to_status FROM production_history h WHERE h.production_order_id = p.id ORDER BY h.id DESC LIMIT 1)
    UNION ALL
    SELECT 'Satinalma satiri teslim alinan = mal kabul satirlari',
           count(*) FROM purchase_order_lines pl
           LEFT JOIN (SELECT purchase_order_line_id, sum(quantity) q FROM goods_receipt_lines GROUP BY 1) g
                  ON g.purchase_order_line_id = pl.id
           WHERE pl.received_qty <> COALESCE(g.q, 0)
    UNION ALL
    SELECT 'Satinalma durumu teslim miktarlariyla uyumlu',
           count(*) FROM purchase_orders po
           WHERE (po.status = 'RECEIVED' AND EXISTS (SELECT 1 FROM purchase_order_lines l WHERE l.purchase_order_id = po.id AND l.received_qty <> l.quantity))
              OR (po.status = 'PARTIALLY_RECEIVED' AND NOT EXISTS (SELECT 1 FROM purchase_order_lines l WHERE l.purchase_order_id = po.id AND l.received_qty > 0))
              OR (po.status IN ('DRAFT','ORDERED','CANCELLED') AND EXISTS (SELECT 1 FROM purchase_order_lines l WHERE l.purchase_order_id = po.id AND l.received_qty > 0))
    UNION ALL
    SELECT 'Satis faturasi toplami = siparis satir fiyatlari toplami',
           count(*) FROM commercial_invoices i
           WHERE i.kind = 'SALES' AND i.total_minor <> (SELECT sum(p.total_minor) FROM order_line_pricing p
                                                        JOIN order_lines l ON l.id = p.order_line_id WHERE l.order_id = i.customer_order_id)
    UNION ALL
    SELECT 'Alis faturasi toplami = satinalma satir fiyatlari toplami',
           count(*) FROM commercial_invoices i
           WHERE i.kind = 'PURCHASE' AND i.total_minor <> (SELECT sum(p.total_minor) FROM purchase_line_pricing p
                                                           JOIN purchase_order_lines l ON l.id = p.purchase_order_line_id WHERE l.purchase_order_id = i.purchase_order_id)
    UNION ALL
    SELECT 'Her fatura icin tek cari kaydi',
           count(*) FROM commercial_invoices i
           WHERE (SELECT count(*) FROM account_ledger_entries e WHERE e.invoice_id = i.id) <> 1
    UNION ALL
    SELECT 'Fason is kabul/red = fason giris toplami',
           count(*) FROM subcontract_jobs j
           LEFT JOIN (SELECT job_id, sum(accepted_quantity) a, sum(rejected_quantity) r FROM subcontract_receipts GROUP BY 1) x
                  ON x.job_id = j.id
           WHERE j.accepted_quantity <> COALESCE(x.a, 0) OR j.rejected_quantity <> COALESCE(x.r, 0)
    UNION ALL
    SELECT 'Iade miktari <= sevk kalemi',
           count(*) FROM (SELECT i.id FROM shipment_items i JOIN customer_returns r ON r.shipment_item_id = i.id
                          GROUP BY i.id, i.quantity HAVING sum(r.quantity) > i.quantity) x
    UNION ALL
    SELECT 'Transfer: teslim alinan transferde hedef lot ayni malzeme',
           count(*) FROM warehouse_transfers t JOIN stock_lots s ON s.id = t.source_lot_id
           JOIN stock_lots d ON d.id = t.destination_lot_id
           WHERE s.material_id <> d.material_id OR d.warehouse_id <> t.destination_warehouse_id
    UNION ALL
    SELECT 'PIECE birimli lotlar tam adet (1000 katlari)',
           count(*) FROM stock_lots l JOIN materials m ON m.id = l.material_id
           WHERE m.unit = 'PIECE' AND (l.physical_qty % 1000 <> 0 OR l.reserved_qty % 1000 <> 0)
    UNION ALL
    SELECT 'Hareket zamani: lot ilk girisinden once tuketim yok',
           count(*) FROM stock_movements m
           JOIN (SELECT lot_id, min(occurred_at) t FROM stock_movements WHERE kind = 'RECEIPT' GROUP BY 1) r ON r.lot_id = m.lot_id
           WHERE m.kind <> 'RECEIPT' AND m.occurred_at < r.t
    UNION ALL
    SELECT 'Gelecek tarihli kayit yok (stok hareketi / siparis)',
           (SELECT count(*) FROM stock_movements WHERE occurred_at > '2026-11-23 10:00+03')
         + (SELECT count(*) FROM customer_orders WHERE created_at > '2026-11-23 10:00+03')
)
SELECT kontrol, ihlal, CASE WHEN ihlal = 0 THEN 'OK' ELSE 'HATA' END AS sonuc FROM checks;
