package com.regulon.sewing.domain;

import com.regulon.pricing.domain.Money;
import java.math.BigDecimal;
import java.math.RoundingMode;
import static com.regulon.masterdata.domain.MasterDataValidation.invalid;

/** Piece-rate pay: {@code minuteRateMinor} kuruş per earned standard minute. */
public record PieceRate(long minuteRateMinor) {
    public PieceRate {
        if (minuteRateMinor < 0 || minuteRateMinor > 1_000_000_000L) invalid("Minute rate must be 0 to 10,000,000.00");
    }

    /** Pay for {@code quantity} pieces of an operation of {@code samMilli} thousandths of a minute: pieces × SAM × rate, rounded half up to kuruş. */
    public long pay(long quantity, long samMilli) {
        if (quantity < 0 || samMilli < 0) invalid("Pieces and standard minutes cannot be negative");
        var pay = BigDecimal.valueOf(quantity).multiply(BigDecimal.valueOf(samMilli)).multiply(BigDecimal.valueOf(minuteRateMinor))
                .divide(BigDecimal.valueOf(1_000), 0, RoundingMode.HALF_UP);
        if (pay.compareTo(BigDecimal.valueOf(Money.MAXIMUM)) > 0) invalid("Pay is too large");
        return pay.longValueExact();
    }
}
