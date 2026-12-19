package com.regulon.common.infrastructure.database;

import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class MigrationRunner {
    private static final Logger LOG = LoggerFactory.getLogger(MigrationRunner.class);
    private final TransactionManager transactions;
    private final List<Migration> migrations;
    private final boolean verifyBundledSchema;
    static final String HISTORY_DDL="""
            CREATE TABLE IF NOT EXISTS schema_history (
                version INTEGER PRIMARY KEY CHECK(version > 0),
                description TEXT NOT NULL CHECK(length(trim(description)) > 0),
                checksum TEXT NOT NULL CHECK(length(checksum) = 64),
                installed_at TEXT NOT NULL DEFAULT (to_char(clock_timestamp() AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.MS"Z"'))
            )
            """;

    public MigrationRunner(TransactionManager transactions, List<Migration> migrations) {
        this(transactions,migrations,false);
    }

    private MigrationRunner(TransactionManager transactions,List<Migration> migrations,boolean verifyBundledSchema) {
        this.transactions = Objects.requireNonNull(transactions);
        this.migrations = List.copyOf(migrations);
        this.verifyBundledSchema=verifyBundledSchema;
        for (int i = 0; i < this.migrations.size(); i++) {
            if (this.migrations.get(i).version() != i + 1) {
                throw new IllegalArgumentException("Migrations must be contiguous and ordered from version 1");
            }
        }
    }

    public static MigrationRunner standard(TransactionManager transactions) {
        return new MigrationRunner(transactions, bundledMigrations(),true);
    }

    static List<Migration> bundledMigrations() {
        return List.of(
                load(1, "foundation", "/db/migration/V001__foundation.sql"),
                load(2, "core_data_and_security", "/db/migration/V002__core_data_and_security.sql"),
                load(3, "orders_inventory_purchasing", "/db/migration/V003__orders_inventory_purchasing.sql"),
                load(4, "production_cutting_sewing", "/db/migration/V004__production_cutting_sewing.sql"),
                load(5, "quality_costing_shipment", "/db/migration/V005__quality_costing_shipment.sql"),
                load(6, "extended_operations", "/db/migration/V006__extended_operations.sql"),
                load(7, "returns_subcontract", "/db/migration/V007__returns_subcontract.sql"),
                load(8, "workflow_completion", "/db/migration/V008__workflow_completion.sql"),
                load(9, "textile_master_data", "/db/migration/V009__textile_master_data.sql"),
                load(10, "commercial_data", "/db/migration/V010__commercial_data.sql"),
                load(11, "sewing_operations", "/db/migration/V011__sewing_operations.sql"),
                load(12, "production_planning", "/db/migration/V012__production_planning.sql"),
                load(13, "quality_defects", "/db/migration/V013__quality_defects.sql"),
                load(14, "shipment_packing", "/db/migration/V014__shipment_packing.sql"),
                load(15, "purchase_dates", "/db/migration/V015__purchase_dates.sql"),
                load(16, "cutting_lays", "/db/migration/V016__cutting_lays.sql"),
                load(17, "sewing_lines", "/db/migration/V017__sewing_lines.sql"),
                load(18, "stock_counts", "/db/migration/V018__stock_counts.sql"),
                load(19, "transfer_cancellation", "/db/migration/V019__transfer_cancellation.sql"),
                load(20, "lot_shades", "/db/migration/V020__lot_shades.sql"),
                load(21, "invoices_and_accounts", "/db/migration/V021__invoices_and_accounts.sql"),
                load(22, "shop_floor_bundles", "/db/migration/V022__shop_floor_bundles.sql"),
                load(23, "product_photos", "/db/migration/V023__product_photos.sql"),
                load(24, "accounting_role", "/db/migration/V024__accounting_role.sql"));
    }

    /** Read-only compatibility check for backup/restore; never creates history or migrates a source. */
    public static void verifyCurrentSchema(Connection connection) throws SQLException {
        var migrations=bundledMigrations();
        var applied=history(connection);
        validateApplied(applied,migrations);
        if(applied.size()!=migrations.size()) throw incompatible("This backup was made by an older version of Regulon. Restore it with that version, or upgrade it there first and take a new backup");
        SchemaIntegrity.verify(connection);
    }

    private static Migration load(int version, String description, String resource) {
        try (InputStream input = MigrationRunner.class.getResourceAsStream(resource)) {
            if (input == null) throw new IOException("Missing migration resource");
            return new Migration(version, description,
                    new String(input.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new DatabaseException("Cannot load bundled database migrations", e);
        }
    }

    /** The history and all pending DDL commit together, including on first startup. */
    public void migrate() {
        transactions.inTransaction(connection -> {
            try (var statement = connection.createStatement()) {
                statement.executeUpdate(HISTORY_DDL);
            }
            Map<Integer, String[]> applied = history(connection);
            validateApplied(applied,migrations);
            for (Migration migration : migrations) {
                if (applied.containsKey(migration.version())) continue;
                // An explicit marker supports semicolons within literals and trigger bodies.
                for (String sql : migration.sql().split("(?m)^-- @statement\\h*\\r?$")) {
                    if (!sql.isBlank()) {
                        try (var statement = connection.createStatement()) {
                            statement.executeUpdate(sql);
                        }
                    }
                }
                try (var statement = connection.prepareStatement(
                        "INSERT INTO schema_history(version, description, checksum) VALUES (?, ?, ?)")) {
                    statement.setInt(1, migration.version());
                    statement.setString(2, migration.description());
                    statement.setString(3, migration.checksum());
                    statement.executeUpdate();
                }
            }
            if(verifyBundledSchema) SchemaIntegrity.verify(connection);
            return null;
        });
        LOG.info("Database schema verified at version {}", migrations.size());
    }

    /** A clear, user-facing refusal: the file is intact but belongs to another application version. */
    private static RegulonException incompatible(String message) { return new RegulonException(ErrorCode.BUSINESS_RULE, message); }

    private static void validateApplied(Map<Integer,String[]> applied,List<Migration> migrations) throws SQLException {
        int expected=1;
        for(int version:applied.keySet().stream().sorted().toList()) {
            if(version!=expected++ || version>migrations.size()) {
                throw incompatible("This database was made by a newer or a different version of Regulon and cannot be opened by this one");
            }
            var migration=migrations.get(version-1);
            var recorded=applied.get(version);
            if(!migration.description().equals(recorded[0]) || !migration.checksum().equals(recorded[1])) {
                throw incompatible("This database was made by a different version of Regulon (data structure step "+version+" differs) and cannot be opened by this one");
            }
        }
    }

    private static Map<Integer, String[]> history(Connection connection) throws SQLException {
        Map<Integer, String[]> history = new HashMap<>();
        try (var statement = connection.prepareStatement("SELECT version, description, checksum FROM schema_history");
             var results = statement.executeQuery()) {
            while (results.next()) {
                history.put(results.getInt(1), new String[]{results.getString(2), results.getString(3)});
            }
        }
        return history;
    }
}
