# Architecture and database design

REGULON uses Java 21, JDBC and local SQLite with a separate JavaFX desktop Maven project. `Backend` wires application services and repositories using constructor injection. Domain code has no JavaFX/JDBC dependencies. The desktop calls public services on a background worker. There is no HTTP server, Spring, ORM or shared network service.

## Transactions

Application services own transactions and pass one connection to participating repositories. Repositories close only statements and result sets, never the caller's connection. Nested transactions, external effects inside callbacks and automatic retries are prohibited. SQL values use prepared statements. Each connection enables foreign keys and a bounded busy timeout; write transactions use IMMEDIATE mode.

Material quantities use integer thousandths of their base unit; garment quantities use whole pieces. TRY amounts use integer minor units or controlled BigDecimal conversion. Financial calculations do not use floating point.

## Schema

Current schema version: **9**. MigrationRunner validates contiguous versions, applied descriptions, raw SQL checksums and required database objects. Applied migrations, including line endings, are immutable. A new change requires a new version. Exact `-- @statement` markers separate complete SQLite statements; triggers may contain internal semicolons.

| Versions | Records |
| --- | --- |
| V001–V002 | Application identity, users/roles, customers, suppliers, products/variants, materials, warehouses |
| V003–V004 | Orders, BOM snapshots, inventory/procurement, production, cutting, sewing |
| V005 | Quality, approved finished stock, shipments, costing |
| V006–V007 | Collections/models, transfers, due dates, deliveries, returns, subcontracting |
| V008 | Activity history, return quality/replacements, subcontract sewing/cost integration |
| V009 | Textile master data: colours, size sets, material and product technical cards, fibre composition, measurement charts |

Textile master data sits beside the base records in 1:1 detail tables, so records without detail keep working. A material card (`material_specs`, `material_compositions`) holds category, knit/woven construction, structure, g/m², width (mm), shrinkage (per-mille) and a fibre composition that totals 100 %. A product technical card (`product_specs`) holds garment type, target group, fit, neckline, sleeve, main fabric (must be a FABRIC card) and size set. Measurement charts (`product_measurements`) store millimetres per point and size. Variants can be generated as size × colour from the palette (SKU `PRODUCT-SIZE-COLOURCODE`), and per-size recipes create one BOM version per variant from the main fabric plus shared trims.

Order lines reference product variants. Production uses an order line and immutable BOM snapshot. Cutting consumes allocated material lots; sewing feeds quality inspection; approved stock can be shipped. Shipment posting changes stock and order fulfillment atomically.

Transfer dispatch removes source stock and receipt credits the destination. Returned goods use a separate quality-approved return ledger, preserving original order fulfillment. Subcontract jobs reserve pending sewing quantities; future receipts update sewing in the same transaction. Cost posting is explicit and one-shot. See [completed workflows](completed-workflows.md).

## Security and storage

Services recheck issued sessions, active accounts and role permissions. Hidden UI buttons do not provide authorization. Passwords are salted and hashed, and no default password is shipped. Errors shown to users do not expose SQL causes.

Runtime databases are under application data. Product photos are validated local sidecar files outside database backups. SQLite is unencrypted; direct OS/file access is the trust boundary. Activity history records supported writes atomically; older edits without a ledger cannot be reconstructed. Security events remain in Administration.

See [backup and restore](operations.md). The legacy ERP backup is never inspected, imported or changed.