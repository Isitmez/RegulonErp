package com.regulon.settings.application;

import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.purchasing.domain.PurchaseValidation;
import com.regulon.security.application.Authorization;
import com.regulon.security.domain.Permission;
import com.regulon.security.domain.Session;
import com.regulon.settings.domain.DocumentType;
import com.regulon.settings.domain.SystemSettings;
import com.regulon.settings.domain.SystemSettingsInput;
import com.regulon.settings.persistence.SettingsRepository;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import static com.regulon.activity.persistence.ActivityRepository.record;
import static com.regulon.masterdata.domain.MasterDataValidation.invalid;
import static com.regulon.masterdata.domain.MasterDataValidation.required;

public final class SettingsService {
    private final TransactionManager transactions;
    private final Authorization authorization;
    private final SettingsRepository settings;

    public SettingsService(TransactionManager transactions, Authorization authorization, SettingsRepository settings) {
        this.transactions = Objects.requireNonNull(transactions);
        this.authorization = Objects.requireNonNull(authorization);
        this.settings = Objects.requireNonNull(settings);
    }

    public SystemSettings get(Session session) {
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            return settings.get(c);
        });
    }

    public SystemSettings update(Session session, SystemSettingsInput input) {
        if (input == null) invalid("Settings input is required");
        String companyName = required(input.companyName(), "Company name", 200);
        String companyContact = input.companyContact() == null ? "" : input.companyContact().strip();
        if (companyContact.length() > 500 || companyContact.chars().anyMatch(Character::isISOControl)) {
            invalid("Company contact must be at most 500 printable characters");
        }
        String reportHeader = required(input.reportHeader(), "Report header", 200);
        if (input.defaultMaterialUnit() == null) invalid("Default material unit is required");
        PurchaseValidation.quantity(input.defaultLowStockThreshold());
        if (input.defaultProductionLeadDays() < 1 || input.defaultProductionLeadDays() > 365) {
            invalid("Default production lead days must be between 1 and 365");
        }
        var normalized = new SystemSettingsInput(
                companyName,
                companyContact,
                reportHeader,
                input.defaultMaterialUnit(),
                input.defaultLowStockThreshold(),
                input.defaultProductionLeadDays(),
                prefix(input.orderPrefix(), "Order prefix"),
                prefix(input.purchasePrefix(), "Purchase prefix"),
                prefix(input.productionPrefix(), "Production prefix"),
                prefix(input.cuttingPrefix(), "Cutting prefix"),
                prefix(input.sewingPrefix(), "Sewing prefix"),
                prefix(input.qualityPrefix(), "Quality prefix"),
                prefix(input.shipmentPrefix(), "Shipment prefix"),
                prefix(input.transferPrefix(), "Transfer prefix"),
                prefix(input.returnPrefix(), "Return prefix"),
                prefix(input.subcontractPrefix(), "Subcontract prefix"));
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_USERS);
            settings.update(c, normalized, actor);
            record(c, actor, "Settings", "UPDATED", normalized.companyName(),
                    "Report header: " + normalized.reportHeader()
                            + "; prefixes: " + normalized.orderPrefix() + ", " + normalized.purchasePrefix()
                            + ", " + normalized.productionPrefix());
            return settings.get(c);
        });
    }

    public String suggestNextNumber(Session session, DocumentType type) {
        if (type == null) invalid("Document type is required");
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            return settings.suggestNextNumber(c, settings.get(c), type);
        });
    }

    public Map<DocumentType, String> suggestAllNextNumbers(Session session) {
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            var current = settings.get(c);
            var map = new EnumMap<DocumentType, String>(DocumentType.class);
            for (var type : DocumentType.values()) {
                map.put(type, settings.suggestNextNumber(c, current, type));
            }
            return Map.copyOf(map);
        });
    }

    private static String prefix(String value, String field) {
        String clean = required(value, field, 20).toUpperCase(Locale.ROOT);
        if (!clean.matches("[A-Z0-9._-]+")) {
            invalid(field + " may contain only ASCII letters, digits, dots, underscores and hyphens");
        }
        return clean;
    }
}
