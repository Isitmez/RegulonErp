package com.regulon.pricing.domain;

import java.time.LocalDate;
import static com.regulon.masterdata.domain.MasterDataValidation.invalid;

/** Base-currency (TRY) value of one unit of {@code currency} on {@code date}, in micros. */
public record ExchangeRate(String currency, LocalDate date, long rateMicros) {
    public ExchangeRate {
        currency = Currency.code(currency);
        if (currency.equals(Money.BASE)) invalid("The base currency TRY has a fixed rate of 1");
        if (date == null) invalid("Rate date is required");
        Money.rate(rateMicros);
    }
}
