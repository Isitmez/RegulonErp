package com.regulon.desktop;

import com.regulon.inventory.domain.Fiber;
import com.regulon.products.domain.GarmentType;
import com.regulon.products.domain.Neckline;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class DisplayTextileTest {
    @Test
    void compositionListsLargestFibreFirst() {
        assertEquals("95% Cotton · 5% Elastane", Display.composition(Map.of(Fiber.ELASTANE, 5, Fiber.COTTON, 95)));
        assertEquals("80% Cotton · 20% Polyester", Display.composition(Map.of(Fiber.POLYESTER, 20, Fiber.COTTON, 80)));
        assertEquals("—", Display.composition(Map.of()));
    }

    @Test
    void tenthsFormatAsCentimetresAndPercent() {
        assertEquals("180 cm", Display.cm(1800));
        assertEquals("18.5 cm", Display.cm(185));
        assertEquals("—", Display.cm(null));
        assertEquals("5%", Display.percent(50));
        assertEquals("3.5%", Display.percent(35));
    }

    @Test
    void tenthsParseOneDecimal() {
        assertEquals(1800, Display.tenths("180"));
        assertEquals(185, Display.tenths("18,5"));
        assertEquals(35, Display.tenths(" 3.5 "));
        assertNull(Display.tenths("  "));
        assertThrows(IllegalArgumentException.class, () -> Display.tenths("18.55"));
        assertThrows(IllegalArgumentException.class, () -> Display.tenths("abc"));
    }

    @Test
    void wholeParsesOptionalInteger() {
        assertEquals(160, Display.whole("160"));
        assertNull(Display.whole(""));
        assertThrows(IllegalArgumentException.class, () -> Display.whole("16.5"));
    }

    @Test
    void enumLabelsReadNaturally() {
        assertEquals("T-shirt", Display.label(GarmentType.T_SHIRT));
        assertEquals("V-neck", Display.label(Neckline.V_NECK));
        assertEquals("Polo collar", Display.label(Neckline.POLO_COLLAR));
        assertEquals("Organic cotton", Display.label(Fiber.ORGANIC_COTTON));
        assertEquals("—", Display.label(null));
    }

    @Test
    void thousandthsParseUpToThreeDecimals() {
        assertEquals(1_250L, Display.thousandths("1,25"));
        assertEquals(3_000L, Display.thousandths("3"));
        assertEquals(50L, Display.thousandths("0.05"));
        assertNull(Display.thousandths(" "));
        assertThrows(IllegalArgumentException.class, () -> Display.thousandths("1.2345"));
        assertThrows(IllegalArgumentException.class, () -> Display.thousandths("0"));
    }
}
