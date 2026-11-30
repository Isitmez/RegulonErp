# Phase 2: Commercial data — currencies, prices, margins, customer stock

Date: 2026-11-30 · Branch: `feature/dashboard-and-sql-refactor`

## Intent

Phase 1 gave products and materials real textile detail, but REGULON still has no money in it except a TRY-only
costing screen where every unit cost is typed by hand. A textile manufacturer buys fabric in USD/EUR, sells by
price lists with quantity breaks, and wants to see the margin of every style and order. Many also cut fabric that the
customer supplies (fason / emanet kumaş). Phase 2 adds that commercial layer so the graduation demo can follow money
from a dollar fabric purchase to the margin of a customer order.

The user asked for: currencies, fabric properties and colour, a customer-specific fabric warehouse, size sets,
bulk pricing, purchasing in foreign currency and automatic margin calculation, and left the design calls to the
builder ("sana bıraktım"). Fibre composition (cotton, polyester …) and size sets already exist from phase 1; this phase
links fabric colour to the palette and builds the rest.

## Goals

1. **Currencies and exchange rates.** TRY, USD, EUR, GBP seeded; more can be added. Daily rates entered by hand
   (TRY per one unit, 6 decimals). TRY is the base currency with a fixed rate of 1.
2. **Purchasing in foreign currency.** A purchase order has a currency; each line has a unit price per base unit
   (metre, kilogram, piece). The rate is locked when the order is placed. Goods receipt updates the material's
   cost in TRY automatically.
3. **Material costs.** Each material has a current TRY unit cost, either entered by hand or set by the last receipt.
4. **Product pricing with quantity breaks (bulk pricing).** A product has a price list in one currency with tiers
   (e.g. 1+ = 9.50 USD, 500+ = 9.00, 1000+ = 8.50), plus labour cost per piece and an overhead percentage.
5. **Automatic margin.** Cost of each variant = latest BOM × material costs + labour + overhead. The pricing view
   shows cost, price in TRY and margin % per variant and tier. "Price from target margin" computes the base price.
6. **Bulk repricing.** Select many products and apply either a target margin or a percentage change in one go.
7. **Priced customer orders.** Order lines are priced automatically from the price list, using the total quantity of
   that product in the order to pick the tier. Confirming the order locks the exchange rate and cost snapshot.
   An order profitability summary shows revenue, cost and margin in TRY.
8. **Customer-owned fabric warehouses.** A warehouse can belong to a customer. Its stock is the customer's
   (supplied fabric): it cannot be bought into, cannot leave that customer's warehouses, can be cut only for that
   customer's orders, and is not costed in that customer's order margin.
9. **Fabric colour.** A material can link to a palette colour (swatch in lists). "Generate colourways" creates one
   material per selected colour (`SJ-160-NAVY`) copying the textile card.
10. **Desktop and demo.** Screens for all of the above; the demo seed creates rates, priced purchases, price lists,
    a customer warehouse and a priced order.

## Non-goals

- Fetching rates from the internet (the app is offline-first; TCMB import can come later).
- Invoicing, payments, ledger, VAT, multi-currency stock valuation (FIFO/average costing).
- Size-based price surcharges (size cost differences already come from per-size BOMs).

## Anti-goals

- Breaking existing workflows or tests: everything new is optional. An order without price lists confirms exactly as
  before; a purchase order without prices still works (currency defaults to TRY).
- Floating-point money. All amounts are integer minor units (2 decimals), rates are integer micros, margins are
  basis points (1/100 %). Rounding is HALF_UP once per line.
- Editing applied migrations V001–V009.

## Approaches considered

- **A. Side tables keyed to existing rows** (chosen): `purchase_order_terms`, `purchase_line_prices`,
  `order_line_prices`, `warehouse_owners`, `material_colors`, `product_pricing`. Same pattern as phase 1; base tables
  and their integrity check stay untouched, and "no price" is a missing row, so old data keeps working.
- **B. `ALTER TABLE ADD COLUMN` on base tables.** Fewer joins, but every existing repository mapping and the
  TRY-only CHECK constraints would change, and old rows would need defaults that look like real prices.
- **C. A separate sales/finance module with its own order documents.** Too big for this phase and duplicates orders.

## Design

### Schema — `V010__commercial_data.sql` (schema version 10)

- `currencies(code PK, name, symbol)`; seed TRY, USD, EUR, GBP.
- `exchange_rates(currency FK, rate_date, rate_micros > 0, PK(currency, rate_date))`; no rows for TRY.
- `material_costs(material_id PK FK, unit_cost_minor ≥ 0, source MANUAL|PURCHASE, reference, updated_at)`.
- `purchase_order_terms(purchase_order_id PK FK, currency FK, rate_micros NULL)` — rate filled when placed.
- `purchase_line_prices(purchase_order_line_id PK FK, unit_price_minor ≥ 0)`.
- `product_pricing(product_id PK FK, currency FK, labour_cost_minor, overhead_bp 0–10000, target_margin_bp NULL 0–9500)`.
- `product_price_tiers(product_id FK, min_quantity ≥ 1, unit_price_minor ≥ 0, PK(product_id, min_quantity))`;
  the service requires a tier at quantity 1.
- `order_line_prices(order_line_id PK FK, currency, unit_price_minor, rate_micros NULL, unit_cost_minor NULL)`.
- `warehouse_owners(warehouse_id PK FK, customer_id FK)`.
- `material_colors(material_id PK FK, color_id FK)`.

### Rules

- Rates: date ≤ today is not required (forward rates allowed), but conversions use the latest rate on or before the
  conversion date. A missing rate is a business-rule error that names the currency.
- Purchase: currency is chosen at creation (default TRY) and can change while DRAFT. Prices editable while DRAFT.
  Placing locks the rate. Receiving a priced line sets `material_costs` to `unit_price × rate` (source PURCHASE,
  reference = order number).
- Product cost per variant uses the variant's latest BOM version. Materials without a cost make the variant cost
  incomplete; the UI lists the missing materials. Overhead applies to materials + labour.
- Margin = (price in TRY − cost) / price in TRY. Price from target margin = cost / (1 − margin), converted to the
  product currency and rounded up to the minor unit. For a product, the highest variant cost is used, so every size
  meets the target.
- Bulk reprice: *target margin* sets the 1+ tier from cost and scales the other tiers by their current ratio to it;
  *percentage change* multiplies every tier. Products without pricing or a computable cost are skipped and reported.
- Order pricing runs inside the order service's transaction on every draft line change: tier by the product's total
  quantity in the order. Unpriced products leave the line unpriced. Confirm locks the rate (latest on or before today)
  and a per-line unit-cost snapshot. A material counts as customer-supplied (cost 0) for an order when the order's
  customer has a lot of it in one of their own warehouses.
- Customer warehouses: the owner can change only while the warehouse holds no stock. Purchase receipts into a customer
  warehouse are rejected (use stock receipt for customer deliveries). Transfers require the same owner on both sides.
  Cutting allocations from a customer warehouse require the production's order to belong to that customer.
- Colourways: code `BASE-COLOR`, name `Base name · Colour name`, same unit, spec copied with the colour reference set
  to the colour name, colour linked. Existing codes are a conflict for the whole operation.

### Permissions (reused)

Currencies, rates, material costs and product pricing: `MANAGE_COSTING`. Purchase prices and currency:
`MANAGE_PURCHASING`. Warehouse owner: `MANAGE_WAREHOUSES`. Material colour and colourways: `MANAGE_MATERIALS`.
Reads: `READ_MASTER_DATA` for master data, `READ_OPERATIONS` for costs, margins and order profitability.

### Desktop

- Master Data → **Currencies** tab: currencies and rate history, "Add rate".
- Materials: colour swatch and TRY cost columns; colour picker in the card; "Colourways" and "Set cost" actions.
- Warehouses: Owner column and owner selection.
- Purchasing: currency on create, unit price on lines, totals in order currency and TRY.
- Product card → **Pricing** tab: currency, labour, overhead, target margin, tier editor and per-variant
  cost / price / margin table with "Price from target margin". Products list → **Bulk pricing** dialog.
- Orders: unit price and line total columns, profitability summary.

## Testing

`CommercialDataTest` covers rates and conversion, purchase currency/prices/rate lock/cost update, product tiers and
validation, variant cost and margin, target-margin price, bulk reprice (both modes, skip reporting), order tier pricing
and lock on confirm, customer warehouse rules (receipt, transfer, cutting, cost exclusion), colour links and
colourways, and permission denial. Existing tests stay green.
