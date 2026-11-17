package com.regulon.customers.persistence;

import com.regulon.customers.domain.Customer;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import com.regulon.common.infrastructure.database.Sql;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

/** Uses the caller's transaction connection and never commits or closes it. */
public final class CustomerRepository {
    private static final String SELECT = "SELECT id, code, name, email, phone FROM customers";

    public Customer insert(Connection c, Customer value) throws SQLException {
        long id = Sql.insert(c, "INSERT INTO customers(code, name, email, phone) VALUES (?, ?, ?, ?)", value.code(), value.name(), value.email(), value.phone());
        return find(c, id).orElseThrow(() -> new SQLException("Inserted record missing"));
    }

    public Customer update(Connection c, Customer value) throws SQLException {
        if (Sql.update(c, "UPDATE customers SET code=?, name=?, email=?, phone=? WHERE id=?", value.code(), value.name(), value.email(), value.phone(), value.id()) != 1)
            throw missing("Customer");
        return value;
    }

    public Optional<Customer> find(Connection c, long id) throws SQLException {
        return Sql.one(c, SELECT + " WHERE id=?", CustomerRepository::map, id);
    }

    public List<Customer> list(Connection c, int limit, int offset) throws SQLException {
        return Sql.list(c, SELECT + " ORDER BY id LIMIT ? OFFSET ?", CustomerRepository::map, limit, offset);
    }

    private static Customer map(ResultSet row) throws SQLException {
        return new Customer(row.getLong("id"), row.getString("code"), row.getString("name"), row.getString("email"), row.getString("phone"));
    }
}
