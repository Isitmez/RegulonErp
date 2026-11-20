package com.regulon.products.persistence;

import com.regulon.products.domain.ProductVariant;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.*;

public final class ProductVariantRepository {
    public ProductVariant insert(Connection connection, ProductVariant value) throws SQLException {
        try (var statement = connection.prepareStatement("INSERT INTO product_variants(product_id,sku,size,color) VALUES (?,?,?,?)")) {
            statement.setLong(1, value.productId());
            statement.setString(2, value.sku());
            statement.setString(3, value.size());
            statement.setString(4, value.color());
            statement.executeUpdate();
            return find(connection, lastId(connection)).orElseThrow(() -> new SQLException("Inserted variant missing"));
        } catch (SQLException exception) {
            throw translate(exception);
        }
    }

    public ProductVariant update(Connection connection, ProductVariant value) throws SQLException {
        try (var statement = connection.prepareStatement("UPDATE product_variants SET sku=?,size=?,color=? WHERE id=?")) {
            statement.setString(1, value.sku());
            statement.setString(2, value.size());
            statement.setString(3, value.color());
            statement.setLong(4, value.id());
            if (statement.executeUpdate() != 1) throw missing("Product variant");
            return find(connection, value.id()).orElseThrow(() -> missing("Product variant"));
        } catch (SQLException exception) {
            throw translate(exception);
        }
    }

    public Optional<ProductVariant> find(Connection connection, long id) throws SQLException {
        try (var statement = connection.prepareStatement("SELECT id,product_id,sku,size,color FROM product_variants WHERE id=?")) {
            statement.setLong(1, id);
            try (var row = statement.executeQuery()) {
                return row.next() ? Optional.of(map(row)) : Optional.empty();
            }
        }
    }

    public List<ProductVariant> list(Connection connection, long productId, int limit, int offset) throws SQLException {
        try (var statement = connection.prepareStatement("SELECT id,product_id,sku,size,color FROM product_variants WHERE product_id=? ORDER BY id LIMIT ? OFFSET ?")) {
            statement.setLong(1, productId);
            statement.setInt(2, limit);
            statement.setInt(3, offset);
            try (var row = statement.executeQuery()) {
                List<ProductVariant> values = new ArrayList<>();
                while (row.next()) values.add(map(row));
                return List.copyOf(values);
            }
        }
    }

    private ProductVariant map(ResultSet row) throws SQLException {
        return new ProductVariant(row.getLong("id"),row.getLong("product_id"),row.getString("sku"),row.getString("size"),row.getString("color"));
    }
}
