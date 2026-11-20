package com.regulon.accounting.domain;

import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.costing.domain.MinorMoney;
import java.math.BigDecimal;
import java.math.RoundingMode;

/** Exact integer and HALF_UP basis-point calculations for TRY minor units. */
public final class PricingMath {
    public static final int MAX_BASIS_POINTS = 10_000;

    private PricingMath() { }

    public static int basisPoints(int bp, String label) {
        if (bp < 0 || bp > MAX_BASIS_POINTS) {
            throw new RegulonException(ErrorCode.INVALID_INPUT,
                    label + " must be between 0 and 10000 basis points (0% to 100%)");
        }
        return bp;
    }

    public static LinePricing forWholeUnits(long lineId, long unitQuantity, long unitPriceMinor, int discountBp, int vatBp) {
        if (unitQuantity <= 0) {
            throw new RegulonException(ErrorCode.INVALID_INPUT, "Order line quantity must be positive");
        }
        MinorMoney.amount(unitPriceMinor);
        basisPoints(discountBp, "Discount rate");
        basisPoints(vatBp, "VAT rate");
        long gross;
        try {
            gross = Math.multiplyExact(unitQuantity, unitPriceMinor);
        } catch (ArithmeticException overflow) {
            throw new RegulonException(ErrorCode.BUSINESS_RULE, "Line gross amount exceeds supported monetary range", overflow);
        }
        MinorMoney.amount(gross);
        return fromGross(lineId, unitPriceMinor, discountBp, vatBp, gross);
    }

    public static LinePricing forScaledMaterialUnits(long lineId, long quantityThousandths, long unitPriceMinor, int discountBp, int vatBp) {
        if (quantityThousandths <= 0) {
            throw new RegulonException(ErrorCode.INVALID_INPUT, "Material line quantity must be positive");
        }
        MinorMoney.amount(unitPriceMinor);
        basisPoints(discountBp, "Discount rate");
        basisPoints(vatBp, "VAT rate");
        long gross = unitPriceMinor == 0 ? 0L : MinorMoney.materialCost(quantityThousandths, unitPriceMinor);
        return fromGross(lineId, unitPriceMinor, discountBp, vatBp, gross);
    }

    public static int marginBasisPoints(long netSalesMinor, long profitMinor) {
        if (netSalesMinor <= 0) return 0;
        try {
            return BigDecimal.valueOf(profitMinor)
                    .multiply(BigDecimal.valueOf(MAX_BASIS_POINTS))
                    .divide(BigDecimal.valueOf(netSalesMinor), 0, RoundingMode.HALF_UP)
                    .intValueExact();
        } catch (ArithmeticException overflow) {
            return profitMinor >= 0 ? MAX_BASIS_POINTS : -MAX_BASIS_POINTS;
        }
    }

    private static LinePricing fromGross(long lineId, long unitPriceMinor, int discountBp, int vatBp, long grossMinor) {
        long discountMinor = applyBasisPoints(grossMinor, discountBp);
        long netMinor = Math.subtractExact(grossMinor, discountMinor);
        long vatMinor = applyBasisPoints(netMinor, vatBp);
        long totalMinor = MinorMoney.add(netMinor, vatMinor);
        return new LinePricing(lineId, unitPriceMinor, discountBp, vatBp,
                grossMinor, discountMinor, netMinor, vatMinor, totalMinor, MinorMoney.CURRENCY);
    }

    private static long applyBasisPoints(long baseMinor, int bp) {
        if (baseMinor == 0 || bp == 0) return 0L;
        return BigDecimal.valueOf(baseMinor)
                .multiply(BigDecimal.valueOf(bp))
                .divide(BigDecimal.valueOf(MAX_BASIS_POINTS), 0, RoundingMode.HALF_UP)
                .longValueExact();
    }
}
