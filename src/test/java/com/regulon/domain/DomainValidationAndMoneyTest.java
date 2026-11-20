package com.regulon.domain;

import com.regulon.accounting.domain.PricingMath;
import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.costing.domain.MinorMoney;
import com.regulon.inventory.domain.MaterialUnit;
import com.regulon.inventory.domain.StockQuantities;
import com.regulon.production.domain.ProductionWip;
import com.regulon.security.infrastructure.PasswordHasher;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DomainValidationAndMoneyTest {

    @Test
    void minorMoneyValidatesBoundsAndCalculatesRoundedMaterialCost() {
        assertEquals(0L, MinorMoney.amount(0L));
        assertEquals(12_345L, MinorMoney.amount(12_345L));

        var negative = assertThrows(RegulonException.class, () -> MinorMoney.amount(-1L));
        assertEquals(ErrorCode.INVALID_INPUT, negative.code());

        var aboveMax = assertThrows(RegulonException.class, () -> MinorMoney.amount(MinorMoney.MAXIMUM + 1));
        assertEquals(ErrorCode.INVALID_INPUT, aboveMax.code());

        // 1.500 meters (1_500 thousandths) * 100 minor TRY/meter = 150 minor TRY
        assertEquals(150L, MinorMoney.materialCost(1_500L, 100L));
        // HALF_UP rounding check: 1.255 units * 1 minor = 1.255 -> 1; 1.500 * 3 = 4.5 -> 5
        assertEquals(5L, MinorMoney.materialCost(1_500L, 3L));

        assertEquals(350L, MinorMoney.add(150L, 200L));
        var overflow = assertThrows(RegulonException.class, () -> MinorMoney.add(MinorMoney.MAXIMUM, 1L));
        assertEquals(ErrorCode.BUSINESS_RULE, overflow.code());
    }

    @Test
    void stockQuantitiesEnforcesPositiveBoundsAndWholePieces() {
        assertEquals(1_000L, StockQuantities.positive(1_000L));
        assertThrows(RegulonException.class, () -> StockQuantities.positive(0L));
        assertThrows(RegulonException.class, () -> StockQuantities.positive(StockQuantities.MAXIMUM + 1));

        assertDoesNotThrow(() -> StockQuantities.forUnit(1_500L, MaterialUnit.METER));
        assertDoesNotThrow(() -> StockQuantities.forUnit(2_250L, MaterialUnit.KILOGRAM));
        assertDoesNotThrow(() -> StockQuantities.forUnit(3_000L, MaterialUnit.PIECE));

        var fractionalPiece = assertThrows(RegulonException.class,
                () -> StockQuantities.forUnit(1_500L, MaterialUnit.PIECE));
        assertEquals(ErrorCode.INVALID_INPUT, fractionalPiece.code());
    }

    @Test
    void productionWipCalculatesPendingQuantitiesAndRejectsInconsistentTotals() {
        var wip = new ProductionWip(500, 450, 400, 350, 20, 300, false);
        assertEquals(50, wip.cuttingPending());
        assertEquals(50, wip.awaitingSewing());
        assertEquals(30, wip.sewingPending());
        assertEquals(50, wip.qualityPending());

        var cancelledWip = new ProductionWip(500, 0, 0, 0, 0, 0, true);
        assertEquals(0, cancelledWip.cuttingPending());

        // Cut cannot exceed planned
        assertThrows(RegulonException.class, () -> new ProductionWip(100, 110, 0, 0, 0));
        // Quality decided cannot exceed sewing completed
        assertThrows(RegulonException.class, () -> new ProductionWip(100, 100, 100, 80, 20, 90, false));
    }

    @Test
    void passwordHasherValidatesLengthAndVerifiesPbkdf2Hashes() {
        assertThrows(RegulonException.class, () -> PasswordHasher.validateNewPassword("short123".toCharArray()));
        assertThrows(RegulonException.class, () -> PasswordHasher.validateNewPassword(new char[129]));

        var hasher = new PasswordHasher();
        char[] valid = "CorrectHorseBattery123!".toCharArray();
        String encoded = hasher.hash(valid);

        assertTrue(encoded.startsWith("pbkdf2-sha256$"));
        assertTrue(hasher.verify(valid, encoded));
        assertFalse(hasher.verify("WrongPassword123!".toCharArray(), encoded));
    }

    @Test
    void pricingMathCalculatesSalesPurchaseDiscountsVatAndMarginsWithHalfUpRounding() {
        // 100 units * 250.00 TRY (25_000 minor) = 2_500_000 gross
        // 10% discount (1000 bp) = 250_000 -> net = 2_250_000
        // 20% VAT (2000 bp) = 450_000 -> total = 2_700_000
        var salesLine = PricingMath.forWholeUnits(1L, 100L, 25_000L, 1_000, 2_000);
        assertEquals(2_500_000L, salesLine.grossMinor());
        assertEquals(250_000L, salesLine.discountMinor());
        assertEquals(2_250_000L, salesLine.netMinor());
        assertEquals(450_000L, salesLine.vatMinor());
        assertEquals(2_700_000L, salesLine.totalMinor());

        // 150.500 meters (150_500 thousandths) * 120.00 TRY (12_000 minor) = 1_806_000 gross
        // 5% discount (500 bp) = 90_300 -> net = 1_715_700
        // 10% VAT (1000 bp) = 171_570 -> total = 1_887_270
        var purchaseLine = PricingMath.forScaledMaterialUnits(2L, 150_500L, 12_000L, 500, 1_000);
        assertEquals(1_806_000L, purchaseLine.grossMinor());
        assertEquals(90_300L, purchaseLine.discountMinor());
        assertEquals(1_715_700L, purchaseLine.netMinor());
        assertEquals(171_570L, purchaseLine.vatMinor());
        assertEquals(1_887_270L, purchaseLine.totalMinor());

        // Margin: net sales 2_000_000, profit 500_000 -> 25.00% = 2500 bp
        assertEquals(2_500, PricingMath.marginBasisPoints(2_000_000L, 500_000L));

        assertThrows(RegulonException.class, () -> PricingMath.basisPoints(-1, "Discount"));
        assertThrows(RegulonException.class, () -> PricingMath.basisPoints(10_001, "VAT"));
    }
}
