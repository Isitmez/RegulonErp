# Architecture and database design

REGULON uses Java 21, JDBC and PostgreSQL 16 (one schema per workspace; the server runs in Docker on this computer, from `docker-compose.yml`, or on another computer) with a separate JavaFX desktop Maven project. `Backend` wires application services and repositories using constructor injection. Domain code has no JavaFX/JDBC dependencies. The desktop calls public services on a background worker. There is no Spring or ORM. Computers work together in one of two ways: they share the PostgreSQL server, or they use the shared ERP service (`com.regulon.central`; the JDK HTTP server on loopback behind Caddy with HTTPS, see [shared ERP](ortak-erp.md)). `Backend` and `RemoteWorkspace` both implement `Workspace`, so the screens are the same either way.

## Transactions

Application services own transactions and pass one connection to participating repositories. Repositories close only statements and result sets, never the caller's connection. Nested transactions, external effects inside callbacks and automatic retries are prohibited. SQL values use prepared statements. Connections come from a small HikariCP pool per workspace, and each connection's `search_path` is its workspace schema. Every transaction first takes a transaction-level advisory lock for its workspace (`pg_advisory_xact_lock`), so workspace transactions run one at a time, also across computers: check-then-write rules (stock left in a lot, an order invoiced once) cannot interleave. The wait for that lock ends after about 10 seconds (`lock_timeout`); nothing is saved and the user gets a clear message to try again.

Material quantities use integer thousandths of their base unit; garment quantities use whole pieces. Money uses integer minor units (two decimals) in its own currency, exchange rates are integer micros (TRY per unit × 1 000 000) and margins are basis points; conversions use controlled BigDecimal rounding (HALF_UP per line). Financial calculations do not use floating point.

## Schema

Current schema version: **24**. MigrationRunner validates contiguous versions, applied descriptions, raw SQL checksums and required database objects. Applied migrations, including line endings, are immutable. A new change requires a new version. Exact `-- @statement` markers separate complete statements; trigger functions (PL/pgSQL, `$fn$ … $fn$`) may contain internal semicolons. Business-rule triggers raise their exact messages with SQLSTATE `P0001`; case-insensitive codes use `citext`; timestamps stay ISO-8601 UTC text.

| Versions | Records |
| --- | --- |
| V001–V002 | Application identity, users/roles, customers, suppliers, products/variants, materials, warehouses |
| V003–V004 | Orders, BOM snapshots, inventory/procurement, production, cutting, sewing |
| V005 | Quality, approved finished stock, shipments, costing |
| V006–V007 | Collections/models, transfers, due dates, deliveries, returns, subcontracting |
| V008 | Activity history, return quality/replacements, subcontract sewing/cost integration |
| V009 | Textile master data: colours, size sets, material and product technical cards, fibre composition, measurement charts |
| V010 | Commercial data: currencies and exchange rates, material costs, purchase currency and prices, product price lists with quantity tiers, order line price snapshots, customer-owned warehouses, material colours |
| V011 | Sewing operations: seeded operation library (machine, standard minutes), product routings, costing settings (minute cost, efficiency) |
| V012 | Production planning: sewing line capacity (operators, minutes per day, working days per week) |
| V013 | Quality defects: seeded defect catalogue (category, critical/major/minor), defects logged per inspection, AQL audits |
| V014 | Shipment packing: pieces per carton, gross/net weight, carrier and tracking number |
| V015 | Purchase order expected delivery dates |
| V016 | Cutting lays (marker length, plies, end allowance, size ratios) grouping cutting batches; cutting completion times |
| V017 | Sewing lines (operators, minutes per day), line assignment of sewing records, output work dates |
| V018 | Minimum stock levels per material, stock counts with expected and counted quantities per lot |
| V019 | Transfer cancellations |
| V020 | Fabric shade per stock lot, mixed-shade approvals |
| V021 | Commercial invoices and current accounts |
| V022 | Shop floor: operators, bundles with QR codes, operation scans, piece rates |
| V023 | Product photos (used by the shared ERP service) |
| V024 | Accounting staff role |

Textile master data sits beside the base records in 1:1 detail tables, so records without detail keep working. A material card (`material_specs`, `material_compositions`) holds category, knit/woven construction, structure, g/m², width (mm), shrinkage (per-mille) and a fibre composition that totals 100 %. A product technical card (`product_specs`) holds garment type, target group, fit, neckline, sleeve, main fabric (must be a FABRIC card) and size set. Measurement charts (`product_measurements`) store millimetres per point and size. Variants can be generated as size × colour from the palette (SKU `PRODUCT-SIZE-COLOURCODE`), and per-size recipes create one BOM version per variant from the main fabric plus shared trims.

Commercial data follows the same side-table pattern (`com.regulon.pricing`). TRY is the base currency; other currencies need a daily rate, and conversions use the latest rate on or before the date. Purchase orders carry a currency and unit prices; placing locks the rate and goods receipt sets the material's TRY cost (`material_costs`). A product price list has quantity tiers in one currency plus labour per piece and an overhead share; variant cost is the latest BOM × material costs + labour + overhead, from which tier margins, a target-margin price and bulk repricing are derived. Draft order lines are priced from the tier matching the product's total quantity in the order, and confirmation freezes the rate and unit cost per line. A warehouse can belong to a customer: its stock cannot be bought into or leave that customer's warehouses, is cut only for that customer's orders, and is not costed in that customer's orders.

Sewing operations (`com.regulon.routing`) keep a library of operations with standard allowed minutes (SAM, thousandths of a minute) and one ordered routing per product; steps copy name, machine and SAM so a product can deviate from the library, and standard routings per garment type are a code table of library codes. When a product has a routing, its labour per piece is total SAM × minute cost ÷ line efficiency (`costing_settings`); otherwise the price list's manual labour applies. Draft orders can be edited per product as a size × colour grid (`OrderService.setProductQuantities`), which reconciles all of that product's lines and reprices once.

Production planning: `ProductionService.planOrder` creates a production order for every unplanned line of a confirmed order in one transaction (latest non-empty BOM, remaining quantity, generated `PR-0001` numbers) and chains them on the sewing line: working days = quantity × SAM ÷ efficiency over operators × minutes per day (five days for products without operations), skipping non-working days. `Numbering` suggests the next `PREFIX-0001` number per document type from existing numeric suffixes. `CuttingService.autoAllocate` reserves every BOM material a batch still needs, customer-owned stock of the production's customer first, then the oldest company lots, with an optional waste allowance for metre/kilogram materials; `suggestConsumption` pre-fills completion so useful consumption equals the BOM exactly.

Quality defects: a seeded defect catalogue classifies defects by category and severity. `QualityService.recordInspection` logs defect counts on an inspection (accumulating), optionally an AQL audit and optionally a decision in one transaction; rejected pieces need at least one defect and their rejection reason is composed from the defects. The audit uses single sampling, normal inspection, general level II (ISO 2859-1 tables I and II-A) for AQL 0.65–6.5: the sample is the larger of the major and minor plans (capped at the lot), critical defects always fail, major and minor fail at their rejection numbers. `stats` gives first-pass yield, audit verdicts, a defect Pareto, categories and products for a period; `work` lists sewn pieces to inspect and inspections awaiting a decision.

Shipping: `ShipmentService.prepare` creates a draft shipment with all its items and packing in one transaction, limited to approved stock that is not on another draft and to what the order lines still need. Cartons are counted per shipment line (pieces ÷ pieces per carton, rounded up). `overview` lists orders with unassigned approved stock and shipments by stage: DRAFT, IN_TRANSIT (posted, not delivered), DELIVERED or CANCELLED.

Purchasing: `PurchaseService.createOrder` creates a purchase order with currency, expected date and all lines in one transaction (optionally placed). `suggestions` compares the remaining BOM need of planned, preparing and cutting productions (minus what their planned cutting already reserved, and leaving out materials the order's customer supplies) with company stock and open purchase lines including drafts, rounds shortages up to whole units and proposes the material's last supplier, currency and price; `createFromSuggestions` turns them into one draft order per supplier. `receiveMany` receives several rolls per line in one transaction (the n-th roll of each line goes on the n-th receipt).

Shop floor:
- **Cutting lays.** `CuttingLayService` combines sizes of one order, product and colour on one marker. A lay is a group of ordinary cutting batches (one per size, ratio × plies pieces), so every cutting rule still applies. `create` starts planned work orders, creates the batches and reserves material: the main fabric for the marker ((marker + end allowance) × plies, converted to kilograms from width and g/m² when needed; never less than the recipe, the surplus shared in proportion to each size's recipe), other metre/kilogram materials for the recipe plus an allowance, pieces exactly; shortages are reported. `complete` posts every batch in one transaction and returns roll ends to stock out of the surplus; useful consumption stays equal to the recipe. `LayMath.suggest` finds ratio and plies that cut the most open pieces with at most eight garments per marker.
- **Sewing lines.** `SewingService.receiveAll` moves every waiting cut batch to a line in one step; `recordOutputs` posts a day's output for many sewing records in one transaction (one bad row rejects the entry). Line efficiency = output × SAM ÷ (operators × minutes); the target is the line's minutes × costing efficiency ÷ the SAM of its work.
- **Inventory control.** `StockControlService.overview` gives every material's company stock, value at current cost, open purchases, open production need and a state (OUT, SHORT, LOW, OK). A stock count snapshots a warehouse's lots; posting turns differences into RECEIPT/CONSUMPTION movements with `COUNT:` keys in one transaction and refuses lots whose stock moved during the count or would fall below reservations.
- **Plan versus actual.** `CostingService.overview` compares, per work order, the recorded estimate or standard cost (recipe × current costs + SAM labour) with actual cost so far (consumed material, labour for pieces sewn, other operation and subcontract costs) against the plan for the work done; `recordPlannedCosts` and `postActualCosts` write the immutable records in bulk (sewing labour once as operation cost `LABOUR:<work order>`).

Order lines reference product variants. Production uses an order line and immutable BOM snapshot. Cutting consumes allocated material lots; sewing feeds quality inspection; approved stock can be shipped. Shipment posting changes stock and order fulfillment atomically.

Transfer dispatch removes source stock and receipt credits the destination. Returned goods use a separate quality-approved return ledger, preserving original order fulfillment. Subcontract jobs reserve pending sewing quantities; future receipts update sewing in the same transaction. Cost posting is explicit and one-shot. See [completed workflows](completed-workflows.md).

## Security and storage

Services recheck issued sessions, active accounts and role permissions. Hidden UI buttons do not provide authorization. Passwords are salted and hashed, and no default password is shipped. Errors shown to users do not expose SQL causes.

Workspaces live on the PostgreSQL server; access to that server (its user and password) is the trust boundary. The desktop picks the server in this order: the shared ERP service in `REGULON_SERVER_URL` (then it never connects to the database), the `REGULON_DB_URL` environment variable (with `REGULON_DB_USER` / `REGULON_DB_PASSWORD`), the server saved with **Server…** on the sign-in screen (kept, password included, in the Windows user's Java preferences), then `localhost:5433/regulon`. The Docker server listens only on its own computer unless `REGULON_DB_BIND` opens it ([steps](../README.md#bir-laptopu-sunucu-yapmak)). Product photos are validated local sidecar files outside database backups. Activity history records supported writes atomically; older edits without a ledger cannot be reconstructed. Security events remain in Administration.

See [backup and restore](operations.md). The legacy ERP backup is never inspected, imported or changed.