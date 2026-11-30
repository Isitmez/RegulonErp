package com.regulon.pricing.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import static com.regulon.masterdata.domain.MasterDataValidation.invalid;

/** Sewing minute cost (TRY minor units) and line efficiency used to turn standard minutes into labour per piece. */
public record CostSettings(long minuteCostMinor, int efficiencyBp) {
    public CostSettings {
        if (minuteCostMinor < 0 || minuteCostMinor > 1_000_000_000L) invalid("Minute cost is out of range");
        if (efficiencyBp < 1_000 || efficiencyBp > 15_000) invalid("Efficiency must be 10% to 150%");
    }

    /** Labour per piece: SAM (thousandths of a minute) × minute cost ÷ efficiency, HALF_UP. */
    public long labourMinor(long totalSamMilli) {
        return BigDecimal.valueOf(totalSamMilli).multiply(BigDecimal.valueOf(minuteCostMinor)).multiply(BigDecimal.valueOf(10_000))
                .divide(BigDecimal.valueOf(1_000L * efficiencyBp), 0, RoundingMode.HALF_UP).longValueExact();
    }
}
