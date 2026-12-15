# Phase 1: Textile master data

Date: 2026-11-30 · Branch: `feature/dashboard-and-sql-refactor`

## Intent

REGULON's workflows (order → production → cutting → sewing → quality → shipment) work, but the master data they rest on is thin. A product is a code and a name. A material is a code, a name and a unit. A garment model has one free-text notes field. Every screen feels like "type one number and move on", and nothing marks the system as a *textile* ERP.

Phase 1 gives products and materials real textile detail: fabric construction, composition, weight and width; garment type, fit, neckline and sleeve; size sets, measurement charts and a colour palette. It also adds quick ways to turn that data into variants and per-size recipes. Later phases (cutting markers, sewing operations and SAM, quality defect catalogue and AQL, size × colour order matrix, sample approval) build on this data.

The team will present REGULON as a graduation project, so the result has to look rich and coherent in a live demo.

## Goals

1. **Material textile card.** Category (fabric, trim, thread, label, packaging), fabric construction (knit/woven/non-woven), structure (e.g. Single jersey, Rib, Interlock, Piqué), weight g/m², usable width, shrinkage in length and width, colour reference, care/supplier notes, fibre composition summing to 100 %.
2. **Product technical card.** Garment type, target group, fit, neckline, sleeve, main fabric (a FABRIC material), size set, season, description and care instructions.
3. **Size sets.** Reusable ordered size lists (e.g. `ADULT-TOPS`: XS S M L XL XXL; `KIDS`: 4Y 6Y 8Y 10Y 12Y).
4. **Measurement chart.** Per product: named points of measure (chest width, body length, sleeve length…) with a value per size and a tolerance, in millimetres.
5. **Colour palette.** Colour code, name, optional Pantone reference and hex swatch.
6. **Variant matrix generator.** Pick sizes from the product's size set and colours from the palette, and create every missing size × colour variant in one go with generated SKUs (`TSH-001-M-NAVY`).
7. **Per-size recipe generator.** Enter main-fabric consumption per size plus shared trims per piece, and create a BOM version for each of the product's variants in one transaction.
8. **Desktop.** Richer material form and list. Products detail becomes a tabbed product card (Overview / Variants / Measurements / Recipe). Master Data gains Colours and Size sets tabs.
9. **Demo data.** The demo seed creates realistic textile records (fabrics, rib, trims; T-shirt, polo, sweatshirt with charts and variants) so a fresh demo workspace looks real.

## Non-goals (later phases)

- Cutting markers, lay planning, sewing operations, SAM, line balancing, defect catalogue, AQL.
- Size × colour order entry matrix, sample/approval workflow, pricing or invoicing.
- Turkish UI localisation. The UI stays in English for consistency. Textile terms appear as data.
- PostgreSQL / multi-PC work (pending team decision).

## Anti-goals

- Breaking existing workflows, data or tests. Existing products, materials and variants without the new details must keep working unchanged, so every new detail is optional.
- Changing applied migrations V001–V008. They are immutable.
- Floating-point maths for quantities.

## Constraints from the codebase

- Java 21, plain JDBC through `Sql`, SQLite `STRICT` tables, migrations with `-- @statement` separators registered in `MigrationRunner.standard`. The new migration is **V009** and the schema version becomes 9. `docs/architecture.md` is updated.
- Services own transactions, call `authorization.require(...)` first, and record activity with `ActivityRepository.record`. Domain records validate in their compact constructors, using `MasterDataValidation`.
- Material quantities are integer thousandths of the base unit. BOM `quantity_per_unit` follows the same rule; PIECE quantities must be whole pieces.
- Permissions are reused. Reads need `READ_MASTER_DATA`. Product cards, charts, size sets and colours need `MANAGE_PRODUCTS`. Material cards need `MANAGE_MATERIALS`. Recipe generation needs `MANAGE_BOM`.
- `SchemaIntegrity` rebuilds the reference schema from bundled migrations, so the new SQL must be valid for that path.

## Approaches considered

- **A. Master data first, then workflows** (chosen). Every later phase reads these fields: cutting needs fabric width, recipes need per-size consumption.
- **B. Workflow by workflow.** Visible progress sooner, but each workflow would stay shallow until the master data exists, and would need revisiting.
- **C. Add new modules.** A longer menu with the same empty screens. Rejected because it doesn't address the "feels empty" problem.

**Storage choice (builder's call, recorded):** new detail tables keyed 1:1 to `materials` and `products` (`material_specs`, `product_specs`) instead of `ALTER TABLE` on the base tables. This keeps base-table definitions (and their integrity check) untouched, makes "no detail yet" a simple missing row, and keeps the existing records and services unchanged.

## Design

### Schema (V009__textile_master_data.sql)

- `colors(id, code UNIQUE, name, pantone NULL, hex NULL CHECK '#RRGGBB')`
- `size_sets(id, code UNIQUE, name)`
- `size_set_sizes(size_set_id, position, label, PK(size_set_id, position), UNIQUE(size_set_id, label))`
- `material_specs(material_id PK FK, category, construction NULL, structure NULL, gsm NULL, width_mm NULL, shrink_length_pm NULL, shrink_width_pm NULL, color_reference NULL, notes NULL)`
  - category ∈ FABRIC, TRIM, THREAD, LABEL, PACKAGING, OTHER
  - construction ∈ KNIT, WOVEN, NON_WOVEN (FABRIC only)
  - gsm 20–1500, width_mm 100–4000, shrinkage in per-mille 0–300
- `material_compositions(material_id FK, fiber, percent 1–100, PK(material_id, fiber))`
  - fibre ∈ COTTON, ORGANIC_COTTON, POLYESTER, RECYCLED_POLYESTER, ELASTANE, VISCOSE, MODAL, LINEN, WOOL, ACRYLIC, NYLON, OTHER
  - the sum of 100 is enforced in the service
- `product_specs(product_id PK FK, garment_type, target_group, fit NULL, neckline NULL, sleeve NULL, main_fabric_id NULL FK materials, size_set_id NULL FK, season NULL, description NULL, care NULL)`
  - garment_type ∈ T_SHIRT, POLO, SWEATSHIRT, HOODIE, SHIRT, BLOUSE, DRESS, SKIRT, TROUSERS, SHORTS, JACKET, OTHER
  - target_group ∈ WOMEN, MEN, UNISEX, GIRLS, BOYS, BABY
  - fit ∈ SLIM, REGULAR, RELAXED, OVERSIZE
  - neckline ∈ CREW, V_NECK, POLO_COLLAR, SHIRT_COLLAR, HOODED, MOCK_NECK, BOAT, NONE
  - sleeve ∈ SLEEVELESS, SHORT, THREE_QUARTER, LONG
- `product_measurements(product_id FK, point, size_label, value_mm 1–5000, tolerance_mm 0–200, PK(product_id, point, size_label))`

### Domain and services

- `masterdata`: `Color`, `SizeSet` (with ordered labels), and `ReferenceDataService` for colour and size-set create, update and list. Size-set labels are uppercase, unique and 1–30 per set. A size set's labels can be replaced only while no product spec uses it; otherwise only its name can change.
- `inventory`: `MaterialSpec` (category, construction, structure, gsm, width, shrinkage, colour ref, notes, composition map) and `Fiber`, `MaterialCategory` and `FabricConstruction` enums. `MaterialService.saveSpec / spec / specs` with these rules:
  - composition is empty or sums to exactly 100
  - construction, gsm and width are allowed only for FABRIC
  - a FABRIC must use the METER or KILOGRAM unit
- `products`: `ProductSpec`, `MeasurementRow`, and the garment enums. `ProductService` gets:
  - `saveSpec / spec`. The main fabric must have a FABRIC spec.
  - `saveMeasurements(productId, rows)` replaces the whole chart. Sizes must belong to the product's size set if one is set.
  - `measurements`.
  - `generateVariants(productId, sizes, colorIds)` creates the missing combinations, skipping existing size/colour pairs, and returns the created variants. SKU = `PRODUCTCODE-SIZE-COLORCODE`, sanitised to the code charset. A clash with another product's SKU is reported as a conflict.
- `materials`: `BomService.generateForProduct(productId, versionLabel, fabricPerSize: Map<size,thousandths>, sharedComponents)` creates one BOM version per variant, from the main fabric (from the product spec) plus shared components, all in one transaction. A variant whose size has no fabric quantity fails the whole operation with a clear message. Version labels must not already exist for those variants.
- Every write records an activity event.

### Desktop

- **Master Data → Materials:** form with unit, category, construction, structure (editable combo with common knit and woven structures), gsm, width (cm, one decimal), shrinkage % (length/width), colour ref and notes, plus a composition row editor (fibre + %, live total). List columns: Code, Name, Category, Construction / Structure, g/m², Width, Composition (e.g. "95% Cotton · 5% Elastane").
- **Master Data → Colours / Size sets:** tables with create/edit. Colours show a swatch.
- **Products → product card:** the right-hand detail becomes tabs:
  - *Overview*: photo, spec summary chips (type · fit · neckline · sleeve), main fabric line, size set, care. "Edit technical card" button.
  - *Variants*: existing table plus a "Generate variants" matrix dialog (size checkboxes × colour checkboxes, preview count).
  - *Measurements*: grid with points as rows and sizes as columns, editable in a dialog, values in cm with one decimal.
  - *Recipe*: latest BOM summary per variant plus a "Generate per-size recipe" dialog (fabric consumption per size in metres, trims × quantity).
- The product list gets Type and Fit columns.

### Demo seed

`ErpDemo` additionally creates:
- colours (white, black, navy, heather grey) and size sets (ADULT-TOPS, KIDS)
- fabrics: Single jersey 100 % cotton 160 g/m² 180 cm; 1×1 Rib 95/5 cotton/elastane 220 g/m²; 3-thread fleece 80/20 cotton/polyester 300 g/m²
- trims: neck label, care label, polybag, buttons
- specs, charts and generated variants for its existing product

Existing demo assertions must keep passing.

## Testing

A new `TextileMasterDataTest` (extends `BackendTest`) covers:
- colour and size-set CRUD and validation
- material spec rules (composition sum, fabric-only fields, unit rule)
- product spec rules (main fabric must be FABRIC)
- measurement chart replacement and size-set membership
- variant generation (count, SKU format, idempotent skip, clash)
- per-size BOM generation (quantities per variant, missing size fails atomically)
- permission denial for a read-only user

All existing tests stay green. The desktop compiles and launches; screens are checked by running the app.

## Left to the builder

Exact class placement inside packages, query shapes, dialog layouts and CSS, the list of suggested fabric structures, and SKU sanitisation details.
