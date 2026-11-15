package com.regulon.customers.persistence;

import com.regulon.customers.domain.*;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.*;

/** Uses the caller's transaction connection and never commits or closes it. */
public final class CustomerRepository {
    public Customer insert(Connection connection, Customer value) throws SQLException {
        try (var statement = connection.prepareStatement("INSERT INTO customers(code, name, email, phone) VALUES (?, ?, ?, ?)")) {
            statement.setString(1, value.code());
            statement.setString(2, value.name());
            statement.setString(3, value.email());
            statement.setString(4, value.phone());
            statement.executeUpdate();
            return find(connection, lastId(connection)).orElseThrow(() -> new SQLException("Inserted record missing"));
        } catch (SQLException exception) {
            throw translate(exception);
        }
    }

    public Customer update(Connection connection, Customer value) throws SQLException {
        try (var statement = connection.prepareStatement("UPDATE customers SET code=?, name=?, email=?, phone=? WHERE id=?")) {
            statement.setString(1, value.code());
            statement.setString(2, value.name());
            statement.setString(3, value.email());
            statement.setString(4, value.phone());
            statement.setLong(5, value.id());
            if (statement.executeUpdate() != 1) throw missing("Customer");
            return value;
        } catch (SQLException exception) {
            throw translate(exception);
        }
    }

    public Optional<Customer> find(Connection connection, long id) throws SQLException {
        try (var statement = connection.prepareStatement("SELECT id, code, name, email, phone FROM customers WHERE id=?")) {
            statement.setLong(1, id);
            try (var row = statement.executeQuery()) {
                return row.next() ? Optional.of(map(row)) : Optional.empty();
            }
        }
    }

    public List<Customer> list(Connection connection, int limit, int offset) throws SQLException {
        try (var statement = connection.prepareStatement("SELECT id, code, name, email, phone FROM customers ORDER BY id LIMIT ? OFFSET ?")) {
            statement.setInt(1, limit);
            statement.setInt(2, offset);
            try (var row = statement.executeQuery()) {
                List<Customer> values = new ArrayList<>();
                while (row.next()) values.add(map(row));
                return List.copyOf(values);
            }
        }
    }

    private Customer map(ResultSet row) throws SQLException {
        return new Customer(row.getLong("id"), row.getString("code"), row.getString("name"), row.getString("email"), row.getString("phone"));
    }
}

