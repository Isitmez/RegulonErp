# Phase 3: Easy entry — size × colour orders, sewing operations, quotations and commercial dashboard

Date: 2026-11-30 · Branch: `feature/dashboard-and-sql-refactor`

## Intent

The user's goal for this phase: make REGULON easy and pleasant to use, so that a user can enter many records
comfortably ("çok fazla işlem olsa bile kullanıcının rahatça ekleyebilmesi"). They left the design calls to the builder.
Three features were agreed: a size × colour order grid, sewing operations with standard minutes (SAM) that feed the
labour cost, and a quotation PDF plus commercial figures on the home screen. Every screen favours bulk entry:
grids with keyboard movement and Excel paste, templates, "copy from another record", live totals and previews.

## Goals

1. **Size × colour order grid.** One dialog per product: rows are colours, columns are sizes (size-set order), cells
   are quantities. Row, column and grand totals and the price break update live. Enter/arrow keys move between cells,
   Ctrl+V pastes a block copied from Excel, "ratio fill" spreads a total over sizes (e.g. 1-2-2-1). Saving replaces
   that product's lines in the draft order in one transaction (0 removes a line). Opens automatically after
   creating an order.
2. **Sewing operations library and product routing.** A seeded library of common knitwear operations (machine type
   and SAM). A product's operation list is edited in one dialog: add many operations from the library at once, load
   the standard routing for the garment type, copy another product's routing, paste "name ⇥ minutes" rows from Excel,
   reorder and adjust SAM, with live totals.
3. **Labour from operations.** Costing settings hold the minute cost (TRY) and line efficiency. A product with an
   operation list gets labour per piece = total SAM × minute cost ÷ efficiency; otherwise the manual labour value
   of its price list is used. A capacity calculator shows pieces per hour/day for a number of operators.
4. **Quotation PDF.** From an order's pricing tab: a designed A4 quotation with customer, styles grouped by colour with
   their size breakdown, unit prices, totals per currency and the TRY equivalent.
5. **Commercial dashboard.** Home gains a row with this month's confirmed revenue, average margin, draft pipeline value,
   today's rates and the top styles by revenue.

## Non-goals

Line balancing per operator, work-in-progress by operation, piece-rate payroll, e-invoice. Editing confirmed orders
through the grid (drafts only, as today).

## Anti-goals

- Breaking existing data, workflows or tests: products without operations keep their manual labour; orders keep
  working line by line.
- Floating point: SAM is stored in thousandths of a minute, money in minor units, efficiency in basis points.

## Approaches considered

- **Order grid as a desktop-only loop over add/update/remove** — rejected: not atomic, and repricing would run per
  cell. Chosen: one backend call `setProductQuantities` that reconciles the lines and reprices once.
- **Operations as BOM components** — rejected: BOM quantities are material thousandths, and labour is not stock.
  Chosen: a separate routing per product (not per variant; sizes share sewing steps).
- **Templates stored in the database** — rejected for now; standard routings are a small code table that refers to
  library codes, so users still edit SAM values in the library.

## Design

Schema `V011__sewing_operations.sql` (schema version 11):
- `sewing_operations(id, code UNIQUE, name, machine, sam_milli 1–600000)`, seeded with about 30 operations.
- `product_operations(product_id, position, operation_id NULL, name, machine, sam_milli, PK(product_id, position))`;
  name/machine/SAM are copied so a product can deviate from the library.
- `costing_settings(id = 1, minute_cost_minor, efficiency_bp 1000–15000)`, seeded with ₺4.50 and 80 %.

Services: `RoutingService` (library list/create/update, product routing get/save/copy, standard routing per garment
type, SAM totals for all products), `PricingService.costSettings/saveCostSettings`, `PricingService.commercialSummary`,
`OrderService.setProductQuantities`. Permissions are reused: library and routings `MANAGE_PRODUCTS`, settings
`MANAGE_COSTING`, reads `READ_MASTER_DATA` / `READ_OPERATIONS`.

## Testing

`EasyEntryTest`: grid reconciliation and repricing, foreign-variant rejection, draft-only rule; library and routing
validation, copy and templates; labour from SAM in variant cost and order lock; commercial summary totals; permissions.
UI checked by running the app on a demo workspace and reviewing screenshots.
