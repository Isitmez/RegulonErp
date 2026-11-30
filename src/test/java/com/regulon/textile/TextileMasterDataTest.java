package com.regulon.textile;

import com.regulon.common.domain.ErrorCode;
import com.regulon.support.BackendTest;
import org.junit.jupiter.api.Test;

import java.util.List;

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
}
