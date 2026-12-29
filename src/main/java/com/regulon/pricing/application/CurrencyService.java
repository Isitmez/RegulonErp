package com.regulon.pricing.application;

import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.pricing.domain.Currency;
import com.regulon.pricing.domain.ExchangeRate;
import com.regulon.pricing.persistence.PricingRepository;
import com.regulon.security.application.Authorization;
import com.regulon.security.domain.Permission;
import com.regulon.security.domain.Session;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import static com.regulon.activity.persistence.ActivityRepository.record;
import static com.regulon.masterdata.domain.MasterDataValidation.invalid;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

/** Currencies and daily exchange rates (TRY per unit). Rates are entered by hand; TRY is fixed at 1. */
public final class CurrencyService implements CurrencyServiceApi {
    private final TransactionManager transactions;
    private final Authorization authorization;
    private final PricingRepository repository;
    private final PricingEngine engine;

    public CurrencyService(TransactionManager transactions, Authorization authorization, PricingRepository repository, PricingEngine engine) {
        this.transactions = Objects.requireNonNull(transactions);
        this.authorization = Objects.requireNonNull(authorization);
        this.repository = Objects.requireNonNull(repository);
        this.engine = Objects.requireNonNull(engine);
    }

    public List<Currency> currencies(Session session) {
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_MASTER_DATA);
            return repository.currencies(c);
        });
    }

    public Currency createCurrency(Session session, String code, String name, String symbol) {
        var value = new Currency(code, name, symbol);
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_COSTING);
            repository.insertCurrency(c, value);
            record(c, actor, "Currencies", "CREATED", value.code(), value.name());
            return value;
        });
    }

    /** Inserts or replaces the rate of a currency for a day. */
    public ExchangeRate setRate(Session session, String currency, LocalDate date, long rateMicros) {
        var rate = new ExchangeRate(currency, date, rateMicros);
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_COSTING);
            if (!repository.currencyExists(c, rate.currency())) throw missing("Currency");
            repository.saveRate(c, rate);
            record(c, actor, "Currencies", "RATE_SET", rate.currency(), rate.date() + " = " + rate.rateMicros() + " micros");
            return rate;
        });
    }

    /** Rate history, newest first; {@code currency} null lists all currencies. */
    public List<ExchangeRate> rates(Session session, String currency, int limit) {
        String code = currency == null ? null : Currency.code(currency);
        if (limit < 1 || limit > 500) invalid("Limit must be 1 to 500");
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_MASTER_DATA);
            return repository.rates(c, code, limit);
        });
    }

    /** The rate used for conversions on {@code date}: the latest one on or before it. TRY is 1 000 000. */
    public Optional<Long> rateOn(Session session, String currency, LocalDate date) {
        String code = Currency.code(currency);
        if (date == null) invalid("Date is required");
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_MASTER_DATA);
            return engine.rate(c, code, date);
        });
    }

    /** Today's applicable rate per currency; currencies without any rate are absent. */
    public Map<String, Long> todaysRates(Session session) {
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_MASTER_DATA);
            var result = new LinkedHashMap<String, Long>();
            for (var currency : repository.currencies(c))
                engine.rate(c, currency.code(), engine.today()).ifPresent(rate -> result.put(currency.code(), rate));
            return result;
        });
    }
}
