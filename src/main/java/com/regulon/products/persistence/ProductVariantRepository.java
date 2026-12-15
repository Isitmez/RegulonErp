package com.regulon.products.persistence;

import com.regulon.common.infrastructure.database.Sql;
import com.regulon.products.domain.ProductVariant;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

/** Uses the caller's transaction connection and never commits or closes it. */
public final class ProductVariantRepository {
    private static final String SELECT = "SELECT id, product_id, sku, size, color FROM product_variants";

    public ProductVariant insert(Connection c, ProductVariant value) throws SQLException {
        long id = Sql.insert(c, "INSERT INTO product_variants(product_id, sku, size, color) VALUES (?, ?, ?, ?)",
                value.productId(), value.sku(), value.size(), value.color());
        return find(c, id).orElseThrow(() -> new SQLException("Inserted variant missing"));
    }

    public Optional<ProductVariant> find(Connection c, long id) throws SQLException {
        return Sql.one(c, SELECT + " WHERE id=?", ProductVariantRepository::map, id);
    }

    public List<ProductVariant> list(Connection c, long productId, int limit, int offset) throws SQLException {
        return Sql.list(c, SELECT + " WHERE product_id=? ORDER BY id LIMIT ? OFFSET ?", ProductVariantRepository::map, productId, limit, offset);
    }

    private static ProductVariant map(ResultSet row) throws SQLException {
        return new ProductVariant(row.getLong("id"), row.getLong("product_id"), row.getString("sku"), row.getString("size"), row.getString("color"));
    }
}
