package com.regulon.desktop;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DisplayCommercialTest {
    @Test
    void moneyUsesCurrencySymbols() {
        assertEquals("$5.90", Display.money(590, "USD"));
        assertEquals("€1,020.00", Display.money(102_000, "EUR"));
        assertEquals("₺549.90", Display.money(54_990, "TRY"));
        assertEquals("12.50 CHF", Display.money(1_250, "CHF"));
        assertEquals("-₺3.00", Display.money(-300, "TRY"));
        assertEquals("—", Display.lira(null));
    }

    @Test
    void ratesAndMarginsFormat() {
        assertEquals("42.4750", Display.rate(42_475_000L));
        assertEquals("36.2%", Display.margin(3_620));
        assertEquals("-4.0%", Display.margin(-400));
        assertEquals("—", Display.margin(null));
    }

    @Test
    void gridHelpers() {
        assertEquals("1200", GridKeys.digits("1.200"));
        assertEquals("1200", GridKeys.digits(" 1 200 "));
        assertEquals("Heather grey", Display.title("HEATHER GREY"));
        assertEquals("—", Display.title(" "));
    }

    @Test
    void inputsParse() {
        assertEquals(590L, Display.minor("5,90"));
        assertEquals(500L, Display.minor("5"));
        assertNull(Display.minor(" "));
        assertThrows(IllegalArgumentException.class, () -> Display.minor("1.234,50"));
        assertEquals(42_475_000L, Display.micros("42.475"));
        assertThrows(IllegalArgumentException.class, () -> Display.micros("0"));
        assertEquals(1_250, Display.basisPoints("12.5", false));
        assertEquals(-500, Display.basisPoints("-5", true));
        assertThrows(IllegalArgumentException.class, () -> Display.basisPoints("-5", false));
        assertEquals("12.5", Display.percentText(1_250));
        assertEquals("5.90", Display.amountText(590L));
    }
}
