package com.regulon.settings.persistence;

import com.regulon.inventory.domain.MaterialUnit;
import com.regulon.settings.domain.DocumentType;
import com.regulon.settings.domain.SystemSettings;
import com.regulon.settings.domain.SystemSettingsInput;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Locale;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.translate;

public final class SettingsRepository {

    public SystemSettings get(Connection c) throws SQLException {
        String sql = """
                SELECT company_name, company_contact, report_header, currency_code,
                       default_material_unit, default_low_stock_threshold, default_production_lead_days,
                       order_prefix, purchase_prefix, production_prefix, cutting_prefix, sewing_prefix,
                       quality_prefix, shipment_prefix, transfer_prefix, return_prefix, subcontract_prefix,
                       updated_by, updated_at
                FROM system_settings
                WHERE id = 1
                """;
        try (var s = c.prepareStatement(sql); var r = s.executeQuery()) {
            if (!r.next()) throw missing("System settings");
            long updatedByVal = r.getLong(18);
            Long updatedBy = r.wasNull() ? null : updatedByVal;
            return new SystemSettings(
                    r.getString(1),
                    r.getString(2),
                    r.getString(3),
                    r.getString(4),
                    MaterialUnit.valueOf(r.getString(5)),
                    r.getLong(6),
                    r.getInt(7),
                    r.getString(8),
                    r.getString(9),
                    r.getString(10),
                    r.getString(11),
                    r.getString(12),
                    r.getString(13),
                    r.getString(14),
                    r.getString(15),
                    r.getString(16),
                    r.getString(17),
                    updatedBy,
                    r.getString(19));
        }
    }

    public void update(Connection c, SystemSettingsInput input, long actor) throws SQLException {
        String sql = """
                UPDATE system_settings
                SET company_name = ?,
                    company_contact = ?,
                    report_header = ?,
                    default_material_unit = ?,
                    default_low_stock_threshold = ?,
                    default_production_lead_days = ?,
                    order_prefix = ?,
                    purchase_prefix = ?,
                    production_prefix = ?,
                    cutting_prefix = ?,
                    sewing_prefix = ?,
                    quality_prefix = ?,
                    shipment_prefix = ?,
                    transfer_prefix = ?,
                    return_prefix = ?,
                    subcontract_prefix = ?,
                    updated_by = ?,
                    updated_at = strftime('%Y-%m-%dT%H:%M:%fZ','now')
                WHERE id = 1
                """;
        try (var s = c.prepareStatement(sql)) {
            s.setString(1, input.companyName());
            s.setString(2, input.companyContact());
            s.setString(3, input.reportHeader());
            s.setString(4, input.defaultMaterialUnit().name());
            s.setLong(5, input.defaultLowStockThreshold());
            s.setInt(6, input.defaultProductionLeadDays());
            s.setString(7, input.orderPrefix());
            s.setString(8, input.purchasePrefix());
            s.setString(9, input.productionPrefix());
            s.setString(10, input.cuttingPrefix());
            s.setString(11, input.sewingPrefix());
            s.setString(12, input.qualityPrefix());
            s.setString(13, input.shipmentPrefix());
            s.setString(14, input.transferPrefix());
            s.setString(15, input.returnPrefix());
            s.setString(16, input.subcontractPrefix());
            s.setLong(17, actor);
            if (s.executeUpdate() != 1) throw missing("System settings");
        } catch (SQLException e) {
            throw translate(e);
        }
    }

    public String suggestNextNumber(Connection c, SystemSettings settings, DocumentType type) throws SQLException {
        String prefix = settings.prefixFor(type);
        String maxSql = switch (type) {
            case CUSTOMER_ORDER -> "SELECT COALESCE(MAX(id), 0) + 1 FROM customer_orders";
            case PURCHASE_ORDER -> "SELECT COALESCE(MAX(id), 0) + 1 FROM purchase_orders";
            case PRODUCTION_ORDER -> "SELECT COALESCE(MAX(id), 0) + 1 FROM production_orders";
            case CUTTING_BATCH -> "SELECT COALESCE(MAX(id), 0) + 1 FROM cutting_records";
            case SEWING_RECORD -> "SELECT COALESCE(MAX(id), 0) + 1 FROM sewing_records";
            case QUALITY_INSPECTION -> "SELECT COALESCE(MAX(id), 0) + 1 FROM quality_inspections";
            case SHIPMENT -> "SELECT COALESCE(MAX(id), 0) + 1 FROM shipments";
            case WAREHOUSE_TRANSFER -> "SELECT COALESCE(MAX(id), 0) + 1 FROM warehouse_transfers";
            case CUSTOMER_RETURN -> "SELECT COALESCE(MAX(id), 0) + 1 FROM customer_returns";
            case SUBCONTRACT_JOB -> "SELECT COALESCE(MAX(id), 0) + 1 FROM subcontract_jobs";
        };
        String existsSql = switch (type) {
            case CUSTOMER_ORDER -> "SELECT 1 FROM customer_orders WHERE order_number = ? COLLATE NOCASE";
            case PURCHASE_ORDER -> "SELECT 1 FROM purchase_orders WHERE order_number = ? COLLATE NOCASE";
            case PRODUCTION_ORDER -> "SELECT 1 FROM production_orders WHERE production_number = ? COLLATE NOCASE";
            case CUTTING_BATCH -> "SELECT 1 FROM cutting_records WHERE cutting_number = ? COLLATE NOCASE";
            case SEWING_RECORD -> "SELECT 1 FROM sewing_records WHERE sewing_number = ? COLLATE NOCASE";
            case QUALITY_INSPECTION -> "SELECT 1 FROM quality_inspections WHERE inspection_number = ? COLLATE NOCASE";
            case SHIPMENT -> "SELECT 1 FROM shipments WHERE shipment_number = ? COLLATE NOCASE";
            case WAREHOUSE_TRANSFER -> "SELECT 1 FROM warehouse_transfers WHERE transfer_number = ? COLLATE NOCASE";
            case CUSTOMER_RETURN -> "SELECT 1 FROM customer_returns WHERE return_number = ? COLLATE NOCASE";
            case SUBCONTRACT_JOB -> "SELECT 1 FROM subcontract_jobs WHERE job_number = ? COLLATE NOCASE";
        };
        long seq = 1;
        try (var s = c.prepareStatement(maxSql); var r = s.executeQuery()) {
            if (r.next()) seq = Math.max(1L, r.getLong(1));
        }
        try (var check = c.prepareStatement(existsSql)) {
            for (int attempts = 0; attempts < 10_000; attempts++) {
                String candidate = prefix + String.format(Locale.ROOT, "%03d", seq + attempts);
                check.setString(1, candidate);
                try (var r = check.executeQuery()) {
                    if (!r.next()) return candidate;
                }
            }
        }
        return prefix + seq;
    }
}
