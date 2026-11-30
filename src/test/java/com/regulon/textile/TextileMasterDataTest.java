package com.regulon.textile;

import com.regulon.common.domain.ErrorCode;
import com.regulon.support.BackendTest;
import org.junit.jupiter.api.Test;

import com.regulon.inventory.domain.*;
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
}
