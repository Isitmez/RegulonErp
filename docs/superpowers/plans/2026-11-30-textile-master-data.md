# Textile Master Data Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Give REGULON real textile master data (material cards, product technical cards, size sets, measurement charts, colours) plus variant and per-size recipe generators, with desktop screens and demo data.

**Architecture:** One new migration (V009) adds 1:1 detail tables beside `materials`/`products` and new reference tables. Existing services gain methods; a new `ReferenceDataService` handles colours and size sets. The desktop extends Master Data and turns the Products detail pane into a tabbed product card.

**Tech Stack:** Java 21, JDBC/SQLite (`Sql` helper), JUnit 5, JavaFX 21.

**Spec:** `docs/superpowers/specs/2026-11-30-textile-master-data-design.md`

## Global Constraints

- New migration is `V009__textile_master_data.sql`, registered as `load(9, "textile_master_data", ...)`; V001–V008 are never edited.
- All new tables are `STRICT`; statements separated by `-- @statement` lines.
- Every service write: `authorization.require(...)` first, then `ActivityRepository.record(...)`.
- Permissions: reads `READ_MASTER_DATA`; colours, size sets, product specs, charts and variants `MANAGE_PRODUCTS`; material specs `MANAGE_MATERIALS`; recipe generation `MANAGE_BOM`.
- Ranges: gsm 20–1500; width_mm 100–4000; shrinkage per-mille 0–300; composition percent 1–100 and total exactly 100 when non-empty; measurement value_mm 1–5000, tolerance_mm 0–200; size set 1–30 labels, each 1–20 chars, uppercase, unique.
- No floating point in domain or persistence. The UI converts cm/% text with `BigDecimal`.
- Existing records without specs keep working; every new detail is optional.
- UI copy is English.

## Review Focus

1. Size labels typed in a different case ("m" vs "M") must match the size set and existing variants. Pinned in Task 3 (`measurementSizesAreCaseInsensitive`) and Task 4 (`generatorMatchesExistingVariantsIgnoringCase`).
2. Changing a FABRIC material's unit to PIECE after its spec is saved must be rejected. Pinned in Task 2 (`fabricUnitCannotBecomePiece`).
3. Changing a product's size set while chart rows use sizes outside the new set must be rejected, not silently orphan the rows. Pinned in Task 3 (`sizeSetChangeRejectedWhenChartUsesOtherSizes`).
4. Relabelling a size set already used by a product must be rejected (name-only edits allowed). Pinned in Task 1 (`usedSizeSetLabelsAreLocked`).
5. Recipe generation where one variant's size lacks fabric consumption must leave no BOM rows at all. Pinned in Task 5 (`missingSizeRollsBackEverything`).

---

### Task 1: Migration V009, colours and size sets

**Files:**
- Create: `src/main/resources/db/migration/V009__textile_master_data.sql` (all tables from the spec's Schema section, in one go)
- Modify: `src/main/java/com/regulon/common/infrastructure/database/MigrationRunner.java:57` (add version 9)
- Create: `src/main/java/com/regulon/masterdata/domain/Color.java`, `SizeSet.java`
- Create: `src/main/java/com/regulon/masterdata/persistence/ReferenceDataRepository.java`
- Create: `src/main/java/com/regulon/masterdata/application/ReferenceDataService.java`
- Modify: `src/main/java/com/regulon/Backend.java` (field, wiring, `referenceData()` accessor)
- Test: `src/test/java/com/regulon/textile/TextileMasterDataTest.java` (extends `BackendTest`)

**Interfaces:**
- Produces:
  - `record Color(long id, String code, String name, String pantone, String hex)`. `hex` is null or `#RRGGBB` uppercased; `pantone` is optional, ≤40 chars.
  - `record SizeSet(long id, String code, String name, List<String> sizes)`. Sizes are stripped, uppercased, unique, 1–30.
  - `ReferenceDataService`: `Color createColor(Session, String code, String name, String pantone, String hex)`, `Color updateColor(Session, long id, String code, String name, String pantone, String hex)`, `List<Color> colors(Session)`, `SizeSet createSizeSet(Session, String code, String name, List<String> sizes)`, `SizeSet updateSizeSet(Session, long id, String code, String name, List<String> sizes)`, `SizeSet sizeSet(Session, long id)`, `List<SizeSet> sizeSets(Session)`.
  - `ReferenceDataRepository`: `Optional<Color> color(Connection, long)`, `Optional<SizeSet> sizeSet(Connection, long)`, `boolean sizeSetInUse(Connection, long)` (used by later tasks).
  - `Backend.referenceData()`.

- [ ] **Step 1: Write failing tests:** `colorsAreCreatedAndListed` (hex `#1f2a44` is stored as `#1F2A44`; a duplicate code fails with `CONFLICT`); `invalidHexIsRejected` (`"blue"` → `INVALID_INPUT`); `sizeSetKeepsOrderAndUppercases` (`["xs","S","m"]` → `["XS","S","M"]`); `duplicateSizeLabelRejected`. (`usedSizeSetLabelsAreLocked` needs product specs, so it is written in Task 3.) `product_measurements` includes a `point_order INTEGER NOT NULL` column so charts keep their row order.
- [ ] **Step 2: Run** `mvn -q test -Dtest=TextileMasterDataTest`. Expected: compilation failure / FAIL.
- [ ] **Step 3: Implement** the migration, domain records, repository, service and Backend wiring. Size sets are stored as rows in `size_set_sizes` ordered by `position`. An update replaces the rows only if the labels changed; changed labels with `sizeSetInUse` → `BUSINESS_RULE "Size labels cannot change while products use this size set"`.
- [ ] **Step 4: Run** `mvn -q test`. Expected: all tests pass, including the existing 55, with the log showing schema version 9.
- [ ] **Step 5: Commit** `feat: add textile reference data (colours, size sets) and V009 schema`.

### Task 2: Material textile cards

**Files:**
- Create: `src/main/java/com/regulon/inventory/domain/MaterialCategory.java`, `FabricConstruction.java`, `Fiber.java`, `MaterialSpec.java`
- Create: `src/main/java/com/regulon/inventory/persistence/MaterialSpecRepository.java`
- Modify: `src/main/java/com/regulon/inventory/application/MaterialService.java` (constructor gets `MaterialSpecRepository`; `update` rejects PIECE for FABRIC)
- Modify: `src/main/java/com/regulon/Backend.java`
- Test: `TextileMasterDataTest`

**Interfaces:**
- Produces:
  - Enum values exactly as in the spec.
  - `record MaterialSpec(long materialId, MaterialCategory category, FabricConstruction construction, String structure, Integer gsm, Integer widthMm, Integer shrinkLengthPm, Integer shrinkWidthPm, String colorReference, String notes, Map<Fiber,Integer> composition)`. The constructor validates ranges and the composition total (empty or 100), and copies the map into an immutable `EnumMap`-ordered map.
  - `MaterialService`: `MaterialSpec saveSpec(Session, MaterialSpec)` (upsert; replaces composition rows), `Optional<MaterialSpec> spec(Session, long materialId)`, `Map<Long, MaterialSpec> specs(Session)`.
  - `MaterialSpecRepository`: `Optional<MaterialSpec> find(Connection, long)`, `Map<Long,MaterialSpec> all(Connection)`, `void save(Connection, MaterialSpec)`.

- [ ] **Step 1: Write failing tests:**
  - `fabricSpecRoundTrips`: METER material, FABRIC/KNIT/"Single jersey"/160/1800/50/30, composition {COTTON:95, ELASTANE:5} → read back equal.
  - `compositionMustTotal100`: {COTTON:90} → `INVALID_INPUT`.
  - `fabricOnlyFieldsRejectedForTrim`: TRIM with gsm 100 → `INVALID_INPUT`.
  - `fabricRequiresMeterOrKilogram`: a PIECE material saved as FABRIC → `BUSINESS_RULE`.
  - `fabricUnitCannotBecomePiece`: FABRIC spec on a METER material, then `update(... PIECE)` → `BUSINESS_RULE`.
- [ ] **Step 2: Run** the tests. Expected: FAIL.
- [ ] **Step 3: Implement.** Domain range checks live in the record. Unit/category rules live in the service, which needs the material row.
- [ ] **Step 4: Run** `mvn -q test`. Expected: all pass.
- [ ] **Step 5: Commit** `feat: add textile material cards with fibre composition`.

### Task 3: Product technical cards and measurement charts

**Files:**
- Create: `src/main/java/com/regulon/products/domain/GarmentType.java`, `TargetGroup.java`, `Fit.java`, `Neckline.java`, `Sleeve.java`, `ProductSpec.java`, `MeasurementRow.java`
- Create: `src/main/java/com/regulon/products/persistence/ProductSpecRepository.java`
- Modify: `src/main/java/com/regulon/products/application/ProductService.java` (constructor gets `ProductSpecRepository`, `MaterialSpecRepository`, `ReferenceDataRepository`)
- Modify: `src/main/java/com/regulon/masterdata/persistence/ReferenceDataRepository.java` (`sizeSetInUse` checks `product_specs`)
- Modify: `src/main/java/com/regulon/Backend.java`
- Test: `TextileMasterDataTest`

**Interfaces:**
- Consumes: `MaterialSpecRepository.find`, `ReferenceDataRepository.sizeSet`.
- Produces:
  - `record ProductSpec(long productId, GarmentType garmentType, TargetGroup targetGroup, Fit fit, Neckline neckline, Sleeve sleeve, Long mainFabricId, Long sizeSetId, String season, String description, String care)`. `garmentType` and `targetGroup` are required; season ≤100, description ≤2000, care ≤1000.
  - `record MeasurementRow(String point, String size, int valueMm, int toleranceMm)`. `point` is 1–80 chars; `size` is uppercased.
  - `ProductService`: `ProductSpec saveSpec(Session, ProductSpec)`, `Optional<ProductSpec> spec(Session, long productId)`, `Map<Long, ProductSpec> specs(Session)`, `List<MeasurementRow> saveMeasurements(Session, long productId, List<MeasurementRow>)` (full replace, max 600 rows, duplicates of point+size rejected), `List<MeasurementRow> measurements(Session, long productId)` (ordered by point insertion order, then size-set order).
  - `ProductSpecRepository`: `Optional<ProductSpec> find(Connection,long)`, `Map<Long,ProductSpec> all(Connection)`, `void save(Connection, ProductSpec)`, `List<MeasurementRow> measurements(Connection,long)`, `void replaceMeasurements(Connection,long,List<MeasurementRow>)`.

- [ ] **Step 1: Write failing tests:**
  - `productSpecRoundTrips`
  - `mainFabricMustBeFabric`: a TRIM material, or a material without a spec → `BUSINESS_RULE`
  - `measurementsReplaceWholeChart`
  - `measurementSizesMustBelongToSizeSet`: "XXXL" not in the set → `INVALID_INPUT`
  - `measurementSizesAreCaseInsensitive`: "m" is accepted and stored "M"
  - `sizeSetChangeRejectedWhenChartUsesOtherSizes`
  - `usedSizeSetLabelsAreLocked`
  - `readOnlyUserCannotSaveSpec`: a user with only a read role → `AUTHORIZATION`. Use the existing user-creation helpers in `BackendTest`.
- [ ] **Step 2: Run** the tests. Expected: FAIL.
- [ ] **Step 3: Implement.** Points keep the order of first appearance via the `point_order` column created in Task 1.
- [ ] **Step 4: Run** `mvn -q test`. Expected: all pass.
- [ ] **Step 5: Commit** `feat: add product technical cards and measurement charts`.

### Task 4: Variant matrix generator

**Files:**
- Modify: `src/main/java/com/regulon/products/application/ProductService.java`
- Test: `TextileMasterDataTest`

**Interfaces:**
- Consumes: `ReferenceDataRepository.color`, `ProductVariantRepository.list/insert`.
- Produces: `List<ProductVariant> generateVariants(Session, long productId, List<String> sizes, List<Long> colorIds)`. Behaviour:
  - Variant colour is stored as the colour **name** uppercased.
  - SKU = `PRODUCTCODE-SIZE-COLORCODE`, with characters outside `[A-Z0-9._-]` replaced by `-`, truncated to 64.
  - Existing (size, colour) pairs are skipped.
  - When the product has a size set, sizes must belong to it.
  - 1–30 sizes and 1–50 colours.
  - One activity event `VARIANTS_GENERATED` with the count.

- [ ] **Step 1: Write failing tests:**
  - `generatesEveryMissingCombination`: 3 sizes × 2 colours → 6 variants, SKU `TSH-001-M-NAVY`
  - `secondRunCreatesNothing`
  - `generatorMatchesExistingVariantsIgnoringCase`: an existing manual variant "m"/"navy" is skipped
  - `skuClashWithOtherProductIsConflict`
- [ ] **Step 2: Run** the tests. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `mvn -q test`. Expected: all pass.
- [ ] **Step 5: Commit** `feat: generate size x colour variants from the product card`.

### Task 5: Per-size recipe generator

**Files:**
- Modify: `src/main/java/com/regulon/materials/application/BomService.java` (constructor gets `ProductSpecRepository`)
- Modify: `src/main/java/com/regulon/materials/persistence/BomRepository.java` (`boolean versionExists(Connection,long variantId,String version)`)
- Modify: `src/main/java/com/regulon/Backend.java`
- Test: `TextileMasterDataTest`

**Interfaces:**
- Consumes: `ProductSpecRepository.find`, `ProductVariantRepository.list`, `BomRepository.insert`.
- Produces: `List<BomVersion> generateForProduct(Session, long productId, String version, Map<String, Long> fabricPerSize, List<BomComponentInput> shared)`. Behaviour:
  - Fabric comes from `ProductSpec.mainFabricId`; none → `BUSINESS_RULE`.
  - Size keys are matched case-insensitively.
  - `shared` must not contain the main fabric, and follows the existing PIECE whole-number rule.
  - A product with no variants → `BUSINESS_RULE`.
  - An existing version label on any variant → `CONFLICT`.
  - All or nothing.

- [ ] **Step 1: Write failing tests:**
  - `createsOneVersionPerVariant`: sizes S/M at 1.200 m and 1.300 m plus a neck label of 1 piece; each variant's BOM has the fabric quantity for its size, 1200 or 1300 thousandths
  - `missingSizeRollsBackEverything`: no BOM versions exist afterwards
  - `productWithoutMainFabricRejected`
  - `duplicateVersionLabelConflicts`
- [ ] **Step 2: Run** the tests. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `mvn -q test`. Expected: all pass.
- [ ] **Step 5: Commit** `feat: generate per-size recipes from the product card`.

### Task 6: Textile demo seed

**Files:**
- Modify: `src/main/java/com/regulon/demo/ErpDemo.java`
- Test: `src/test/java/com/regulon/DemoWorkflowTest.java`

**Interfaces:**
- Consumes: Tasks 1–5 service methods.

- [ ] **Step 1: Add assertion** `demoCreatesTextileCatalog` to `DemoWorkflowTest`: after the demo there are ≥4 colours and ≥2 size sets, the demo fabric has a FABRIC spec whose composition totals 100, and the demo product has a spec with a main fabric and a non-empty chart.
- [ ] **Step 2: Run** it. Expected: FAIL.
- [ ] **Step 3: Implement.** Seed the records from the spec's Demo seed section. Existing DEMO-FABRIC becomes "Single jersey" with 100 % cotton, 160 g/m², 1800 mm. Do not change quantities that the existing demo assertions rely on. Add specs and charts to the existing product, and new products (polo, sweatshirt) with generated variants.
- [ ] **Step 4: Run** `mvn -q test`. Expected: all pass.
- [ ] **Step 5: Commit** `feat: seed realistic textile catalogue in demo workspace`.

### Task 7: Desktop: Master Data materials, colours, size sets

**Files:**
- Modify: `desktop/src/main/java/com/regulon/desktop/ModuleScreens.java` (`definitions()`, `createMaterial`)
- Create: `desktop/src/main/java/com/regulon/desktop/TextileForms.java` (material card dialog with composition editor; colour and size-set dialogs)
- Modify: `desktop/src/main/java/com/regulon/desktop/Display.java` (enum labels, composition summary, mm→cm, per-mille→%)
- Modify: `desktop/src/main/resources/com/regulon/desktop/regulon.css`, `regulon-dark.css` (swatch and chip styles)

**Interfaces:**
- Consumes: `MaterialService.saveSpec/specs`, `ReferenceDataService`.
- Produces: `Display.composition(Map<Fiber,Integer>) -> String` ("95% Cotton · 5% Elastane"), `Display.cm(Integer mm) -> String`, `Display.label(Enum<?>) -> String` (title case, underscores to spaces). Task 8 uses these.

- [ ] **Step 1: Implement** the material dialog. It creates or updates the material and then saves its spec. The composition editor shows rows of fibre + percent with a live total label that turns red when the total isn't 100, and Save is disabled unless the composition is empty or totals 100. Materials list columns follow the spec. Add Colours and Size sets tabs, each with create/edit and a swatch cell for colours.
- [ ] **Step 2: Build** with `mvn -q install -DskipTests` at the root, then `mvn -q -f desktop/pom.xml compile`. Expected: success.
- [ ] **Step 3: Run the app** (`mvn -q -f desktop/pom.xml javafx:run`) and open a demo workspace. Check that the Materials list shows composition and width, and that a new fabric with a 95/5 composition saves.
- [ ] **Step 4: Commit** `feat(desktop): textile material cards, colours and size sets`.

### Task 8: Desktop: tabbed product card

**Files:**
- Modify: `desktop/src/main/java/com/regulon/desktop/ProductCatalog.java`
- Create: `desktop/src/main/java/com/regulon/desktop/ProductCardTabs.java` (Overview, Variants, Measurements, Recipe tabs and their dialogs)
- Modify: the CSS files

**Interfaces:**
- Consumes: `ProductService.spec/saveSpec/measurements/saveMeasurements/generateVariants`, `BomService.generateForProduct/list`, `ReferenceDataService`, and the `Display` helpers from Task 7.

- [ ] **Step 1: Implement:**
  - The product list gets Type and Fit columns.
  - The detail pane becomes a `TabPane`. Overview has the photo, chips (type · fit · neckline · sleeve), main fabric with its composition, size set, care, and an "Edit technical card" button.
  - Variants has the existing table plus a "Generate variants" dialog with size and colour checkboxes and a live "N new variants" count.
  - Measurements is a grid with points as rows and sizes as columns, in cm. Its edit dialog uses one text field per cell, with "+ Point" and remove buttons.
  - Recipe lists variants with their latest BOM version and fabric quantity. Its "Generate per-size recipe" dialog takes a version label, metres per size and trim rows (material + quantity).
- [ ] **Step 2: Build** as in Task 7. Expected: success.
- [ ] **Step 3: Run the app** with a demo workspace. Check that the T-shirt card shows its chips, chart and generated variants, that generating variants for the polo creates the expected count, and that generating a recipe shows per-size quantities.
- [ ] **Step 4: Commit** `feat(desktop): tabbed textile product card`.

### Task 9: Documentation and final verification

**Files:**
- Modify: `docs/architecture.md` (schema version 9; V009 row: "Textile master data: colours, size sets, material and product specs, measurement charts")
- Modify: `README.md` if it lists features

- [ ] **Step 1: Update** the docs.
- [ ] **Step 2: Run** `mvn -q test` and the desktop build. Expected: all tests pass, build succeeds.
- [ ] **Step 3: Commit** `docs: describe textile master data (schema v9)`.
