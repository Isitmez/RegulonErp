package com.regulon.textile;

import com.regulon.common.domain.ErrorCode;
import com.regulon.support.BackendTest;
import org.junit.jupiter.api.Test;

import com.regulon.inventory.domain.*;
import com.regulon.products.domain.*;
import com.regulon.security.domain.Role;
import com.regulon.materials.domain.BomComponentInput;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class TextileMasterDataTest extends BackendTest {

    // ------------------------------------------------------------------ colours and size sets

    @Test
    void colorsAreCreatedAndListed() {
        var navy = backend.referenceData().createColor(admin, "NAVY", "Navy", "19-4024 TCX", "#1f2a44");
        assertEquals("#1F2A44", navy.hex());
        assertEquals("19-4024 TCX", navy.pantone());
        assertEquals(List.of(navy), backend.referenceData().colors(admin));
        fails(ErrorCode.DUPLICATE_OPERATION, () -> backend.referenceData().createColor(admin, "navy", "Other", null, null));
    }

    @Test
    void invalidHexIsRejected() {
        fails(ErrorCode.INVALID_INPUT, () -> backend.referenceData().createColor(admin, "BLUE", "Blue", null, "blue"));
    }

    @Test
    void sizeSetKeepsOrderAndUppercases() {
        var set = backend.referenceData().createSizeSet(admin, "ADULT", "Adult tops", List.of("xs", " S ", "m"));
        assertEquals(List.of("XS", "S", "M"), set.sizes());
        assertEquals(set, backend.referenceData().sizeSet(admin, set.id()));
        var renamed = backend.referenceData().updateSizeSet(admin, set.id(), "ADULT", "Adult tops v2", List.of("XS", "S", "M", "L"));
        assertEquals(List.of("XS", "S", "M", "L"), renamed.sizes());
        assertEquals(List.of(renamed), backend.referenceData().sizeSets(admin));
    }

    @Test
    void duplicateSizeLabelRejected() {
        fails(ErrorCode.INVALID_INPUT, () -> backend.referenceData().createSizeSet(admin, "BAD", "Bad", List.of("M", "m")));
        fails(ErrorCode.INVALID_INPUT, () -> backend.referenceData().createSizeSet(admin, "EMPTY", "Empty", List.of()));
    }

    // ------------------------------------------------------------------ material cards

    protected long fabric(String code) {
        return backend.materials().create(admin, code, "Single jersey", MaterialUnit.METER).id();
    }

    protected MaterialSpec jersey(long material) {
        return new MaterialSpec(material, MaterialCategory.FABRIC, FabricConstruction.KNIT, "Single jersey", 160, 1800, 50, 30,
                "Navy", null, Map.of(Fiber.COTTON, 95, Fiber.ELASTANE, 5));
    }

    @Test
    void fabricSpecRoundTrips() {
        long id = fabric("FAB-1");
        var saved = backend.materials().saveSpec(admin, jersey(id));
        assertEquals(jersey(id), saved);
        assertEquals(saved, backend.materials().spec(admin, id).orElseThrow());
        assertEquals(Map.of(id, saved), backend.materials().specs(admin));
        var updated = backend.materials().saveSpec(admin, new MaterialSpec(id, MaterialCategory.FABRIC, FabricConstruction.KNIT,
                "Single jersey", 180, 1800, 50, 30, null, null, Map.of(Fiber.COTTON, 100)));
        assertEquals(Map.of(Fiber.COTTON, 100), backend.materials().spec(admin, id).orElseThrow().composition());
        assertEquals(180, updated.gsm());
    }

    @Test
    void compositionMustTotal100() {
        long id = fabric("FAB-1");
        fails(ErrorCode.INVALID_INPUT, () -> backend.materials().saveSpec(admin, new MaterialSpec(id, MaterialCategory.FABRIC,
                FabricConstruction.KNIT, null, null, null, null, null, null, null, Map.of(Fiber.COTTON, 90))));
    }

    @Test
    void fabricOnlyFieldsRejectedForTrim() {
        long id = backend.materials().create(admin, "LBL-1", "Neck label", MaterialUnit.PIECE).id();
        fails(ErrorCode.INVALID_INPUT, () -> backend.materials().saveSpec(admin, new MaterialSpec(id, MaterialCategory.TRIM,
                null, null, 100, null, null, null, null, null, Map.of())));
        var label = backend.materials().saveSpec(admin, new MaterialSpec(id, MaterialCategory.LABEL, null, null, null, null, null, null,
                null, "Woven satin label", Map.of(Fiber.POLYESTER, 100)));
        assertEquals(MaterialCategory.LABEL, label.category());
    }

    @Test
    void fabricRequiresMeterOrKilogram() {
        long id = backend.materials().create(admin, "PCS-1", "Odd", MaterialUnit.PIECE).id();
        fails(ErrorCode.BUSINESS_RULE, () -> backend.materials().saveSpec(admin, jersey(id)));
    }

    @Test
    void fabricUnitCannotBecomePiece() {
        long id = fabric("FAB-1");
        backend.materials().saveSpec(admin, jersey(id));
        fails(ErrorCode.BUSINESS_RULE, () -> backend.materials().update(admin, id, "FAB-1", "Single jersey", MaterialUnit.PIECE));
        assertEquals(MaterialUnit.KILOGRAM, backend.materials().update(admin, id, "FAB-1", "Single jersey", MaterialUnit.KILOGRAM).unit());
    }

    // ------------------------------------------------------------------ product cards and measurement charts

    protected long sizeSet() {
        return backend.referenceData().createSizeSet(admin, "ADULT", "Adult tops", List.of("S", "M", "L")).id();
    }

    protected ProductSpec tee(long product, Long fabric, Long sizeSet) {
        return new ProductSpec(product, GarmentType.T_SHIRT, TargetGroup.UNISEX, Fit.REGULAR, Neckline.CREW, Sleeve.SHORT,
                fabric, sizeSet, "SS27", "Basic crew-neck tee", "Wash at 30°C");
    }

    @Test
    void productSpecRoundTrips() {
        long fabric = fabric("FAB-1");
        backend.materials().saveSpec(admin, jersey(fabric));
        long product = backend.products().create(admin, "TSH-001", "Basic tee").id();
        long set = sizeSet();
        var saved = backend.products().saveSpec(admin, tee(product, fabric, set));
        assertEquals(tee(product, fabric, set), saved);
        assertEquals(saved, backend.products().spec(admin, product).orElseThrow());
        assertEquals(Map.of(product, saved), backend.products().specs(admin));
    }

    @Test
    void mainFabricMustBeFabric() {
        long product = backend.products().create(admin, "TSH-001", "Basic tee").id();
        long noSpec = fabric("FAB-1");
        fails(ErrorCode.BUSINESS_RULE, () -> backend.products().saveSpec(admin, tee(product, noSpec, null)));
        long label = backend.materials().create(admin, "LBL-1", "Label", MaterialUnit.PIECE).id();
        backend.materials().saveSpec(admin, new MaterialSpec(label, MaterialCategory.LABEL, null, null, null, null, null, null, null, null, Map.of()));
        fails(ErrorCode.BUSINESS_RULE, () -> backend.products().saveSpec(admin, tee(product, label, null)));
    }

    @Test
    void measurementsReplaceWholeChart() {
        long product = backend.products().create(admin, "TSH-001", "Basic tee").id();
        backend.products().saveSpec(admin, tee(product, null, sizeSet()));
        backend.products().saveMeasurements(admin, product, List.of(
                new MeasurementRow("Chest width", "S", 480, 10), new MeasurementRow("Chest width", "M", 510, 10)));
        var chart = backend.products().saveMeasurements(admin, product, List.of(
                new MeasurementRow("Body length", "L", 720, 15), new MeasurementRow("Chest width", "M", 510, 10),
                new MeasurementRow("Body length", "S", 680, 15)));
        assertEquals(List.of(new MeasurementRow("Body length", "S", 680, 15), new MeasurementRow("Body length", "L", 720, 15),
                new MeasurementRow("Chest width", "M", 510, 10)), chart);
        assertEquals(chart, backend.products().measurements(admin, product));
        fails(ErrorCode.INVALID_INPUT, () -> backend.products().saveMeasurements(admin, product, List.of(
                new MeasurementRow("Chest width", "M", 510, 10), new MeasurementRow("chest width", "m", 500, 10))));
    }

    @Test
    void measurementSizesMustBelongToSizeSet() {
        long product = backend.products().create(admin, "TSH-001", "Basic tee").id();
        backend.products().saveSpec(admin, tee(product, null, sizeSet()));
        fails(ErrorCode.INVALID_INPUT, () -> backend.products().saveMeasurements(admin, product,
                List.of(new MeasurementRow("Chest width", "XXXL", 600, 10))));
    }

    @Test
    void measurementSizesAreCaseInsensitive() {
        long product = backend.products().create(admin, "TSH-001", "Basic tee").id();
        backend.products().saveSpec(admin, tee(product, null, sizeSet()));
        var chart = backend.products().saveMeasurements(admin, product, List.of(new MeasurementRow("Chest width", "m", 510, 10)));
        assertEquals("M", chart.getFirst().size());
    }

    @Test
    void sizeSetChangeRejectedWhenChartUsesOtherSizes() {
        long product = backend.products().create(admin, "TSH-001", "Basic tee").id();
        backend.products().saveSpec(admin, tee(product, null, sizeSet()));
        backend.products().saveMeasurements(admin, product, List.of(new MeasurementRow("Chest width", "L", 540, 10)));
        long kids = backend.referenceData().createSizeSet(admin, "KIDS", "Kids", List.of("4Y", "6Y")).id();
        fails(ErrorCode.BUSINESS_RULE, () -> backend.products().saveSpec(admin, tee(product, null, kids)));
    }

    @Test
    void usedSizeSetLabelsAreLocked() {
        long product = backend.products().create(admin, "TSH-001", "Basic tee").id();
        long set = sizeSet();
        backend.products().saveSpec(admin, tee(product, null, set));
        fails(ErrorCode.BUSINESS_RULE, () -> backend.referenceData().updateSizeSet(admin, set, "ADULT", "Adult tops", List.of("S", "M")));
        assertEquals("Adult tops renamed", backend.referenceData().updateSizeSet(admin, set, "ADULT", "Adult tops renamed", List.of("S", "M", "L")).name());
    }

    @Test
    void readOnlyUserCannotSaveSpec() {
        long product = backend.products().create(admin, "TSH-001", "Basic tee").id();
        var viewer = user("viewer", Role.VIEWER);
        fails(ErrorCode.AUTHORIZATION, () -> backend.products().saveSpec(viewer, tee(product, null, null)));
        assertTrue(backend.products().spec(viewer, product).isEmpty());
    }

    // ------------------------------------------------------------------ variant matrix generator

    protected record Tee(long product, long navy, long white) { }

    protected Tee teeWithColours() {
        long product = backend.products().create(admin, "TSH-001", "Basic tee").id();
        backend.products().saveSpec(admin, tee(product, null, sizeSet()));
        long navy = backend.referenceData().createColor(admin, "NAVY", "Navy", null, "#1F2A44").id();
        long white = backend.referenceData().createColor(admin, "WHT", "White", null, "#FFFFFF").id();
        return new Tee(product, navy, white);
    }

    @Test
    void generatesEveryMissingCombination() {
        var t = teeWithColours();
        var created = backend.products().generateVariants(admin, t.product(), List.of("S", "M", "L"), List.of(t.navy(), t.white()));
        assertEquals(6, created.size());
        var medium = created.stream().filter(v -> v.sku().equals("TSH-001-M-NAVY")).findFirst().orElseThrow();
        assertEquals("M", medium.size());
        assertEquals("NAVY", medium.color());
        assertEquals(6, backend.products().listVariants(admin, t.product()).size());
    }

    @Test
    void secondRunCreatesNothing() {
        var t = teeWithColours();
        backend.products().generateVariants(admin, t.product(), List.of("S", "M"), List.of(t.navy()));
        assertEquals(List.of(), backend.products().generateVariants(admin, t.product(), List.of("S", "M"), List.of(t.navy())));
        assertEquals(1, backend.products().generateVariants(admin, t.product(), List.of("S", "M", "L"), List.of(t.navy())).size());
    }

    @Test
    void generatorMatchesExistingVariantsIgnoringCase() {
        var t = teeWithColours();
        backend.products().createVariant(admin, t.product(), "MANUAL-1", "m", "navy");
        assertEquals(List.of(), backend.products().generateVariants(admin, t.product(), List.of("m"), List.of(t.navy())));
    }

    @Test
    void generatorRejectsSizesOutsideSizeSet() {
        var t = teeWithColours();
        fails(ErrorCode.INVALID_INPUT, () -> backend.products().generateVariants(admin, t.product(), List.of("XXXL"), List.of(t.navy())));
        assertEquals(0, backend.products().listVariants(admin, t.product()).size());
    }

    @Test
    void skuClashWithOtherProductIsConflict() {
        var t = teeWithColours();
        long other = backend.products().create(admin, "OTHER", "Other").id();
        backend.products().createVariant(admin, other, "TSH-001-M-NAVY", "XL", "RED");
        fails(ErrorCode.DUPLICATE_OPERATION, () -> backend.products().generateVariants(admin, t.product(), List.of("S", "M"), List.of(t.navy())));
        assertEquals(0, backend.products().listVariants(admin, t.product()).size());
    }

    // ------------------------------------------------------------------ per-size recipe generator

    protected record Recipe(long product, long fabric, long label, List<ProductVariant> variants) { }

    protected Recipe recipeSetup() {
        long fabric = fabric("FAB-1");
        backend.materials().saveSpec(admin, jersey(fabric));
        long label = backend.materials().create(admin, "LBL-1", "Neck label", MaterialUnit.PIECE).id();
        long product = backend.products().create(admin, "TSH-001", "Basic tee").id();
        backend.products().saveSpec(admin, tee(product, fabric, sizeSet()));
        long navy = backend.referenceData().createColor(admin, "NAVY", "Navy", null, null).id();
        var variants = backend.products().generateVariants(admin, product, List.of("S", "M"), List.of(navy));
        return new Recipe(product, fabric, label, variants);
    }

    @Test
    void createsOneVersionPerVariant() {
        var r = recipeSetup();
        var versions = backend.boms().generateForProduct(admin, r.product(), "V1", Map.of("s", 1_200L, "M", 1_300L),
                List.of(new BomComponentInput(r.label(), 1_000)));
        assertEquals(2, versions.size());
        for (var variant : r.variants()) {
            var bom = backend.boms().list(admin, variant.id()).getFirst();
            long expected = variant.size().equals("S") ? 1_200 : 1_300;
            assertEquals("V1", bom.version());
            assertTrue(bom.components().contains(new BomComponentInput(r.fabric(), expected)), bom.components().toString());
            assertTrue(bom.components().contains(new BomComponentInput(r.label(), 1_000)));
        }
    }

    @Test
    void missingSizeRollsBackEverything() {
        var r = recipeSetup();
        fails(ErrorCode.BUSINESS_RULE, () -> backend.boms().generateForProduct(admin, r.product(), "V1", Map.of("S", 1_200L), List.of()));
        for (var variant : r.variants()) assertEquals(List.of(), backend.boms().list(admin, variant.id()));
    }

    @Test
    void productWithoutMainFabricRejected() {
        long product = backend.products().create(admin, "TSH-002", "No fabric").id();
        backend.products().saveSpec(admin, tee(product, null, null));
        fails(ErrorCode.BUSINESS_RULE, () -> backend.boms().generateForProduct(admin, product, "V1", Map.of("M", 1_000L), List.of()));
    }

    @Test
    void sharedComponentsCannotRepeatMainFabric() {
        var r = recipeSetup();
        fails(ErrorCode.INVALID_INPUT, () -> backend.boms().generateForProduct(admin, r.product(), "V1", Map.of("S", 1_200L, "M", 1_300L),
                List.of(new BomComponentInput(r.fabric(), 100))));
    }

    @Test
    void duplicateVersionLabelConflicts() {
        var r = recipeSetup();
        backend.boms().generateForProduct(admin, r.product(), "V1", Map.of("S", 1_200L, "M", 1_300L), List.of());
        fails(ErrorCode.DUPLICATE_OPERATION, () -> backend.boms().generateForProduct(admin, r.product(), "V1", Map.of("S", 1_200L, "M", 1_300L), List.of()));
    }
}
