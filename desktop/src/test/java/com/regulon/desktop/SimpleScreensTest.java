package com.regulon.desktop;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The screen-simplicity rules: short notes and at most three KPI tiles. */
class SimpleScreensTest {
    @Test
    void notesShowTheirFirstSentence() {
        assertEquals("Balance = invoiced − collected.", FloorKit.firstSentence("Balance = invoiced − collected. A positive balance is still open."));
        assertEquals("One sentence only.", FloorKit.firstSentence("One sentence only."));
        assertEquals("Cut 1.5 m per piece.", FloorKit.firstSentence("Cut 1.5 m per piece. Waste is extra."), "decimals do not end a sentence");
        assertEquals("Use e.g. Bank transfer as reference.", FloorKit.firstSentence("Use e.g. Bank transfer as reference. Then save."));
        assertEquals("", FloorKit.firstSentence(null));
    }

    @Test
    void invalidInputShowsTheServicesOwnReason() {
        var wrongPassword = new com.regulon.common.domain.RegulonException(com.regulon.common.domain.ErrorCode.INVALID_INPUT,
                "Backup password is incorrect or the backup file is damaged");
        assertEquals("Backup password is incorrect or the backup file is damaged", Display.error(wrongPassword));
        assertTrue(Display.error(new com.regulon.common.domain.RegulonException(com.regulon.common.domain.ErrorCode.INVALID_INPUT, " "))
                .startsWith("Check fields"), "a blank reason falls back to the general hint");
        assertEquals("You do not have permission for this action.",
                Display.error(new com.regulon.common.domain.RegulonException(com.regulon.common.domain.ErrorCode.AUTHORIZATION, "internal detail")));
    }

    @Test
    void aScreenShowsAtMostThreeKpis() {
        assertThrows(IllegalArgumentException.class, () -> FloorKit.kpis(null, null, null, null));
    }
}
