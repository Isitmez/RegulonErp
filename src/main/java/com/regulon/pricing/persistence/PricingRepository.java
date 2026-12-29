package com.regulon.pricing.persistence;

import com.regulon.common.infrastructure.database.Sql;
import com.regulon.pricing.domain.*;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** SQL for currencies, rates, material costs, price lists and commercial snapshots. Uses the caller's connection. */
public final class PricingRepository {

    // ------------------------------------------------------------------ currencies and rates

    public List<Currency> currencies(Connection c) throws SQLException {
        return Sql.list(c, "SELECT code, name, symbol FROM currencies ORDER BY code<>'TRY', code",
                r -> new Currency(r.getString(1), r.getString(2), r.getString(3)));
    }

    public boolean currencyExists(Connection c, String code) throws SQLException {
        return Sql.exists(c, "SELECT 1 FROM currencies WHERE code=?", code);
    }

    public void insertCurrency(Connection c, Currency value) throws SQLException {
        Sql.update(c, "INSERT INTO currencies(code, name, symbol) VALUES (?, ?, ?)", value.code(), value.name(), value.symbol());
    }

    public void saveRate(Connection c, ExchangeRate rate) throws SQLException {
        Sql.update(c, """
                INSERT INTO exchange_rates(currency, rate_date, rate_micros) VALUES (?, ?, ?)
                ON CONFLICT(currency, rate_date) DO UPDATE SET rate_micros=excluded.rate_micros""",
                rate.currency(), rate.date(), rate.rateMicros());
    }

    public Optional<ExchangeRate> latestRate(Connection c, String currency, LocalDate onOrBefore) throws SQLException {
        return Sql.one(c, "SELECT currency, rate_date, rate_micros FROM exchange_rates WHERE currency=? AND rate_date<=? ORDER BY rate_date DESC LIMIT 1",
                PricingRepository::rate, currency, onOrBefore);
    }

    public List<ExchangeRate> rates(Connection c, String currency, int limit) throws SQLException {
        return Sql.list(c, """
                SELECT currency, rate_date, rate_micros FROM exchange_rates WHERE (? IS NULL OR currency=?)
                ORDER BY rate_date DESC, currency LIMIT ?""", PricingRepository::rate, currency, currency, limit);
    }

    private static ExchangeRate rate(ResultSet r) throws SQLException {
        return new ExchangeRate(r.getString(1), LocalDate.parse(r.getString(2)), r.getLong(3));
    }

    // ------------------------------------------------------------------ material costs

    public void saveMaterialCost(Connection c, long material, long unitCost, CostSource source, String reference) throws SQLException {
        Sql.update(c, """
                INSERT INTO material_costs(material_id, unit_cost_minor, source, reference) VALUES (?, ?, ?, ?)
                ON CONFLICT(material_id) DO UPDATE SET unit_cost_minor=excluded.unit_cost_minor, source=excluded.source,
                    reference=excluded.reference, updated_at=to_char(clock_timestamp() AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.MS"Z"')""",
                material, unitCost, source, reference);
    }

    public Map<Long, MaterialCost> materialCosts(Connection c) throws SQLException {
        var result = new LinkedHashMap<Long, MaterialCost>();
        for (var cost : Sql.list(c, "SELECT material_id, unit_cost_minor, source, reference, updated_at FROM material_costs ORDER BY material_id",
                PricingRepository::cost)) result.put(cost.materialId(), cost);
        return result;
    }

    public Optional<MaterialCost> materialCost(Connection c, long material) throws SQLException {
        return Sql.one(c, "SELECT material_id, unit_cost_minor, source, reference, updated_at FROM material_costs WHERE material_id=?",
                PricingRepository::cost, material);
    }

    private static MaterialCost cost(ResultSet r) throws SQLException {
        return new MaterialCost(r.getLong(1), r.getLong(2), CostSource.valueOf(r.getString(3)), r.getString(4), r.getString(5));
    }

    public boolean materialExists(Connection c, long id) throws SQLException {
        return Sql.exists(c, "SELECT 1 FROM materials WHERE id=?", id);
    }

    // ------------------------------------------------------------------ price lists

    public boolean productExists(Connection c, long id) throws SQLException {
        return Sql.exists(c, "SELECT 1 FROM products WHERE id=?", id);
    }

    public void savePricing(Connection c, ProductPricing pricing) throws SQLException {
        Sql.update(c, "DELETE FROM product_price_tiers WHERE product_id=?", pricing.productId());
        Sql.update(c, """
                INSERT INTO product_pricing(product_id, currency, labour_cost_minor, overhead_bp, target_margin_bp) VALUES (?, ?, ?, ?, ?)
                ON CONFLICT(product_id) DO UPDATE SET currency=excluded.currency, labour_cost_minor=excluded.labour_cost_minor,
                    overhead_bp=excluded.overhead_bp, target_margin_bp=excluded.target_margin_bp""",
                pricing.productId(), pricing.currency(), pricing.labourCostMinor(), pricing.overheadBp(), pricing.targetMarginBp());
        for (var tier : pricing.tiers())
            Sql.update(c, "INSERT INTO product_price_tiers(product_id, min_quantity, unit_price_minor) VALUES (?, ?, ?)",
                    pricing.productId(), tier.minQuantity(), tier.unitPriceMinor());
    }

    public Optional<ProductPricing> pricing(Connection c, long productId) throws SQLException {
        var tiers = tiers(c, productId);
        return Sql.one(c, "SELECT product_id, currency, labour_cost_minor, overhead_bp, target_margin_bp FROM product_pricing WHERE product_id=?",
                r -> pricing(r, tiers.getOrDefault(r.getLong(1), List.of())), productId);
    }

    public Map<Long, ProductPricing> pricings(Connection c) throws SQLException {
        var tiers = tiers(c, null);
        var result = new LinkedHashMap<Long, ProductPricing>();
        for (var p : Sql.list(c, "SELECT product_id, currency, labour_cost_minor, overhead_bp, target_margin_bp FROM product_pricing ORDER BY product_id",
                r -> pricing(r, tiers.getOrDefault(r.getLong(1), List.of())))) result.put(p.productId(), p);
        return result;
    }

    private static ProductPricing pricing(ResultSet r, List<PriceTier> tiers) throws SQLException {
        int margin = r.getInt(5);
        Integer target = r.wasNull() ? null : margin;
        return new ProductPricing(r.getLong(1), r.getString(2), r.getLong(3), r.getInt(4), target, tiers);
    }

    private static Map<Long, List<PriceTier>> tiers(Connection c, Long productId) throws SQLException {
        record Row(long product, PriceTier tier) { }
        String sql = "SELECT product_id, min_quantity, unit_price_minor FROM product_price_tiers"
                + (productId == null ? "" : " WHERE product_id=?") + " ORDER BY product_id, min_quantity";
        Sql.Mapper<Row> mapper = r -> new Row(r.getLong(1), new PriceTier(r.getLong(2), r.getLong(3)));
        var rows = productId == null ? Sql.list(c, sql, mapper) : Sql.list(c, sql, mapper, productId);
        var result = new HashMap<Long, List<PriceTier>>();
        for (var row : rows) result.computeIfAbsent(row.product(), k -> new ArrayList<>()).add(row.tier());
        return result;
    }

    // ------------------------------------------------------------------ variant costs

    public record VariantRow(long id, long productId, String sku, String size, String color) { }

    public List<VariantRow> variants(Connection c, long productId) throws SQLException {
        return Sql.list(c, "SELECT id, product_id, sku, size, color FROM product_variants WHERE product_id=? ORDER BY id",
                r -> new VariantRow(r.getLong(1), r.getLong(2), r.getString(3), r.getString(4), r.getString(5)), productId);
    }

    public Optional<VariantRow> variant(Connection c, long variantId) throws SQLException {
        return Sql.one(c, "SELECT id, product_id, sku, size, color FROM product_variants WHERE id=?",
                r -> new VariantRow(r.getLong(1), r.getLong(2), r.getString(3), r.getString(4), r.getString(5)), variantId);
    }

    public Optional<Long> latestBom(Connection c, long variantId) throws SQLException {
        return Sql.one(c, "SELECT id FROM bom_versions WHERE variant_id=? ORDER BY id DESC LIMIT 1", r -> r.getLong(1), variantId);
    }

    /** Material id → quantity per unit (thousandths of the base unit). */
    public Map<Long, Long> bomComponents(Connection c, long bomId) throws SQLException {
        var result = new LinkedHashMap<Long, Long>();
        for (var row : Sql.list(c, "SELECT material_id, quantity_per_unit FROM bom_components WHERE bom_version_id=? ORDER BY material_id",
                r -> new long[]{r.getLong(1), r.getLong(2)}, bomId)) result.put(row[0], row[1]);
        return result;
    }

    /** Materials the customer has (or had) stock of in one of their own warehouses. */
    public List<Long> customerSuppliedMaterials(Connection c, long customerId) throws SQLException {
        return Sql.list(c, """
                SELECT DISTINCT l.material_id FROM stock_lots l JOIN warehouse_owners o ON o.warehouse_id=l.warehouse_id
                WHERE o.customer_id=? ORDER BY l.material_id""", r -> r.getLong(1), customerId);
    }

    // ------------------------------------------------------------------ labour from sewing operations

    public CostSettings costSettings(Connection c) throws SQLException {
        return Sql.one(c, "SELECT minute_cost_minor, efficiency_bp FROM costing_settings WHERE id=1",
                r -> new CostSettings(r.getLong(1), r.getInt(2))).orElse(new CostSettings(0, 10_000));
    }

    public void saveCostSettings(Connection c, CostSettings settings) throws SQLException {
        Sql.update(c, """
                INSERT INTO costing_settings(id, minute_cost_minor, efficiency_bp) VALUES (1, ?, ?)
                ON CONFLICT(id) DO UPDATE SET minute_cost_minor=excluded.minute_cost_minor, efficiency_bp=excluded.efficiency_bp""",
                settings.minuteCostMinor(), settings.efficiencyBp());
    }

    /** Total SAM (thousandths of a minute) of the product's routing, empty when it has no operations. */
    public Optional<Long> routingSam(Connection c, long productId) throws SQLException {
        long count = Sql.number(c, "SELECT COUNT(*) FROM product_operations WHERE product_id=?", productId);
        return count == 0 ? Optional.empty() : Optional.of(Sql.number(c, "SELECT SUM(sam_milli) FROM product_operations WHERE product_id=?", productId));
    }

    public record OrderInPeriod(long id, String status) { }

    /** A non-cancelled order created in a period with its customer and creation day (UTC). */
    public record PeriodOrder(long id, String status, long customerId, String customer, LocalDate created) { }

    public List<PeriodOrder> periodOrders(Connection c, LocalDate from, LocalDate to) throws SQLException {
        return Sql.list(c, """
                SELECT o.id, o.status, o.customer_id, cu.name, substr(o.created_at,1,10) FROM customer_orders o JOIN customers cu ON cu.id=o.customer_id
                WHERE substr(o.created_at,1,10) BETWEEN ? AND ? AND o.status<>'CANCELLED' ORDER BY o.id LIMIT 5000""",
                r -> new PeriodOrder(r.getLong(1), r.getString(2), r.getLong(3), r.getString(4), LocalDate.parse(r.getString(5))), from, to);
    }

    public List<OrderInPeriod> ordersCreated(Connection c, LocalDate from, LocalDate to) throws SQLException {
        return Sql.list(c, """
                SELECT id, status FROM customer_orders WHERE substr(created_at,1,10) BETWEEN ? AND ? AND status<>'CANCELLED'
                ORDER BY id LIMIT 2000""", r -> new OrderInPeriod(r.getLong(1), r.getString(2)), from, to);
    }

    public record ProductName(long id, String code, String name) { }

    public Optional<ProductName> product(Connection c, long productId) throws SQLException {
        return Sql.one(c, "SELECT id, code, name FROM products WHERE id=?", r -> new ProductName(r.getLong(1), r.getString(2), r.getString(3)), productId);
    }

    // ------------------------------------------------------------------ order snapshots

    public record OrderLineRow(long lineId, long variantId, long productId, String sku, long quantity) { }

    public List<OrderLineRow> orderLines(Connection c, long orderId) throws SQLException {
        return Sql.list(c, """
                SELECT l.id, l.variant_id, v.product_id, v.sku, l.quantity FROM order_lines l JOIN product_variants v ON v.id=l.variant_id
                WHERE l.order_id=? ORDER BY l.id""", r -> new OrderLineRow(r.getLong(1), r.getLong(2), r.getLong(3), r.getString(4), r.getLong(5)), orderId);
    }

    public record OrderHead(long id, long customerId, String status) { }

    public Optional<OrderHead> order(Connection c, long orderId) throws SQLException {
        return Sql.one(c, "SELECT id, customer_id, status FROM customer_orders WHERE id=?",
                r -> new OrderHead(r.getLong(1), r.getLong(2), r.getString(3)), orderId);
    }

    public record LinePrice(long lineId, String currency, long unitPriceMinor, Long rateMicros, Long unitCostMinor) { }

    public Map<Long, LinePrice> linePrices(Connection c, long orderId) throws SQLException {
        var result = new LinkedHashMap<Long, LinePrice>();
        for (var p : Sql.list(c, """
                SELECT p.order_line_id, p.currency, p.unit_price_minor, p.rate_micros, p.unit_cost_minor
                FROM order_line_prices p JOIN order_lines l ON l.id=p.order_line_id WHERE l.order_id=? ORDER BY l.id""",
                r -> new LinePrice(r.getLong(1), r.getString(2), r.getLong(3), Sql.nullableLong(r, "rate_micros"),
                        Sql.nullableLong(r, "unit_cost_minor")), orderId)) result.put(p.lineId(), p);
        return result;
    }

    public void clearOrderPrices(Connection c, long orderId) throws SQLException {
        Sql.update(c, "DELETE FROM order_line_prices WHERE order_line_id IN (SELECT id FROM order_lines WHERE order_id=?)", orderId);
    }

    public void forgetLine(Connection c, long lineId) throws SQLException {
        Sql.update(c, "DELETE FROM order_line_prices WHERE order_line_id=?", lineId);
    }

    public void insertLinePrice(Connection c, long lineId, String currency, long unitPrice) throws SQLException {
        Sql.update(c, "INSERT INTO order_line_prices(order_line_id, currency, unit_price_minor) VALUES (?, ?, ?)", lineId, currency, unitPrice);
    }

    public void lockLinePrice(Connection c, long lineId, long rateMicros, Long unitCost) throws SQLException {
        Sql.update(c, "UPDATE order_line_prices SET rate_micros=?, unit_cost_minor=? WHERE order_line_id=?", rateMicros, unitCost, lineId);
    }

    // ------------------------------------------------------------------ purchase terms

    public record PurchaseTerms(String currency, Long rateMicros) { }

    public Optional<PurchaseTerms> purchaseTerms(Connection c, long orderId) throws SQLException {
        return Sql.one(c, "SELECT currency, rate_micros FROM purchase_order_terms WHERE purchase_order_id=?",
                r -> new PurchaseTerms(r.getString(1), Sql.nullableLong(r, "rate_micros")), orderId);
    }

    public void savePurchaseTerms(Connection c, long orderId, String currency, Long rateMicros) throws SQLException {
        Sql.update(c, """
                INSERT INTO purchase_order_terms(purchase_order_id, currency, rate_micros) VALUES (?, ?, ?)
                ON CONFLICT(purchase_order_id) DO UPDATE SET currency=excluded.currency, rate_micros=excluded.rate_micros""",
                orderId, currency, rateMicros);
    }

    public Map<Long, Long> purchasePrices(Connection c, long orderId) throws SQLException {
        var result = new LinkedHashMap<Long, Long>();
        for (var row : Sql.list(c, """
                SELECT p.purchase_order_line_id, p.unit_price_minor FROM purchase_line_prices p
                JOIN purchase_order_lines l ON l.id=p.purchase_order_line_id WHERE l.purchase_order_id=? ORDER BY l.id""",
                r -> new long[]{r.getLong(1), r.getLong(2)}, orderId)) result.put(row[0], row[1]);
        return result;
    }

    public void savePurchasePrice(Connection c, long lineId, long unitPrice) throws SQLException {
        Sql.update(c, """
                INSERT INTO purchase_line_prices(purchase_order_line_id, unit_price_minor) VALUES (?, ?)
                ON CONFLICT(purchase_order_line_id) DO UPDATE SET unit_price_minor=excluded.unit_price_minor""", lineId, unitPrice);
    }

    public void forgetPurchaseLine(Connection c, long lineId) throws SQLException {
        Sql.update(c, "DELETE FROM purchase_line_prices WHERE purchase_order_line_id=?", lineId);
    }

    /** Material ids of a production's BOM snapshot with gross quantity per unit. */
    public Map<Long, Long> productionMaterials(Connection c, long productionId) throws SQLException {
        var result = new LinkedHashMap<Long, Long>();
        for (var row : Sql.list(c, "SELECT material_id, quantity_per_unit FROM production_materials WHERE production_order_id=? ORDER BY material_id",
                r -> new long[]{r.getLong(1), r.getLong(2)}, productionId)) result.put(row[0], row[1]);
        return result;
    }

    public Optional<Long> productionCustomer(Connection c, long productionId) throws SQLException {
        return Sql.one(c, """
                SELECT o.customer_id FROM production_orders p JOIN order_lines l ON l.id=p.order_line_id
                JOIN customer_orders o ON o.id=l.order_id WHERE p.id=?""", r -> r.getLong(1), productionId);
    }
}
