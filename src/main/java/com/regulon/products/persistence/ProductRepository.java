package com.regulon.products.persistence;

import com.regulon.common.infrastructure.database.Sql;
import com.regulon.products.domain.Product;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

/** Uses the caller's transaction connection and never commits or closes it. */
public final class ProductRepository {
    private static final String SELECT = "SELECT id, code, name FROM products";

    public Product insert(Connection c, Product value) throws SQLException {
        long id = Sql.insert(c, "INSERT INTO products(code, name) VALUES (?, ?)", value.code(), value.name());
        return find(c, id).orElseThrow(() -> new SQLException("Inserted record missing"));
    }

    public Product update(Connection c, Product value) throws SQLException {
        if (Sql.update(c, "UPDATE products SET code=?, name=? WHERE id=?", value.code(), value.name(), value.id()) != 1) throw missing("Product");
        return value;
    }

    public Optional<Product> find(Connection c, long id) throws SQLException {
        return Sql.one(c, SELECT + " WHERE id=?", ProductRepository::map, id);
    }

    public List<Product> list(Connection c, int limit, int offset) throws SQLException {
        return Sql.list(c, SELECT + " ORDER BY id LIMIT ? OFFSET ?", ProductRepository::map, limit, offset);
    }

    private static Product map(ResultSet row) throws SQLException {
        return new Product(row.getLong("id"), row.getString("code"), row.getString("name"));
    }
}
