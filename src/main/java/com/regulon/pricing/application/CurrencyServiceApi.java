package com.regulon.pricing.application;

import com.regulon.pricing.domain.Currency;
import com.regulon.pricing.domain.ExchangeRate;
import com.regulon.security.domain.Session;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public interface CurrencyServiceApi {
    List<Currency> currencies(Session session);
    Currency createCurrency(Session session, String code, String name, String symbol);
    ExchangeRate setRate(Session session, String currency, LocalDate date, long rateMicros);
    List<ExchangeRate> rates(Session session, String currency, int limit);
    Optional<Long> rateOn(Session session, String currency, LocalDate date);
    Map<String, Long> todaysRates(Session session);
}
