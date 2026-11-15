package com.regulon.costing.domain;

import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import java.math.BigDecimal;
import java.math.RoundingMode;

/** Single-currency TRY minor units. Round once per material line, HALF_UP. */
public final class MinorMoney {
    public static final long MAXIMUM = 1_000_000_000_000_000L;
    public static final String CURRENCY = "TRY";
    private MinorMoney() { }

    public static long amount(long value) {
        if (value < 0 || value > MAXIMUM) throw new RegulonException(ErrorCode.INVALID_INPUT,
                "Money must be between zero and " + MAXIMUM + " minor units");
        return value;
    }

    public static long materialCost(long fixedPointQuantity, long unitCostMinor) {
        if (fixedPointQuantity <= 0) throw new RegulonException(ErrorCode.INVALID_INPUT,"Material quantity must be positive");
        amount(unitCostMinor);
        try {
            long result = BigDecimal.valueOf(fixedPointQuantity).multiply(BigDecimal.valueOf(unitCostMinor))
                    .divide(BigDecimal.valueOf(1_000),0,RoundingMode.HALF_UP).longValueExact();
            if (result > MAXIMUM) throw overflow();
            return result;
        } catch (ArithmeticException failure) {
            throw new RegulonException(ErrorCode.BUSINESS_RULE,"Calculated cost exceeds the supported monetary range",failure);
        }
    }

    public static long add(long first,long second) {
        try {
            long total=Math.addExact(first,second);
            if(total<0 || total>MAXIMUM) throw overflow();
            return total;
        } catch(ArithmeticException failure) {
            throw new RegulonException(ErrorCode.BUSINESS_RULE,"Cost total exceeds the supported monetary range",failure);
        }
    }

    private static RegulonException overflow() {
        return new RegulonException(ErrorCode.BUSINESS_RULE,"Cost exceeds the supported monetary range");
    }
}
