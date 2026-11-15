package com.regulon.inventory.persistence;

import com.regulon.inventory.domain.*;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.*;

/** Uses the caller's transaction connection and never commits or closes it. */
public final class WarehouseRepository {
    public Warehouse insert(Connection connection, Warehouse value) throws SQLException {
        try (var statement = connection.prepareStatement("INSERT INTO warehouses(code, name) VALUES (?, ?)")) {
            statement.setString(1, value.code());
            statement.setString(2, value.name());
            statement.executeUpdate();
            return find(connection, lastId(connection)).orElseThrow(() -> new SQLException("Inserted record missing"));
        } catch (SQLException exception) {
            throw translate(exception);
        }
    }

    public Warehouse update(Connection connection, Warehouse value) throws SQLException {
        try (var statement = connection.prepareStatement("UPDATE warehouses SET code=?, name=? WHERE id=?")) {
            statement.setString(1, value.code());
            statement.setString(2, value.name());
            statement.setLong(3, value.id());
            if (statement.executeUpdate() != 1) throw missing("Warehouse");
            return value;
        } catch (SQLException exception) {
            throw translate(exception);
        }
    }

    public Optional<Warehouse> find(Connection connection, long id) throws SQLException {
        try (var statement = connection.prepareStatement("SELECT id, code, name FROM warehouses WHERE id=?")) {
            statement.setLong(1, id);
            try (var row = statement.executeQuery()) {
                return row.next() ? Optional.of(map(row)) : Optional.empty();
            }
        }
    }

    public List<Warehouse> list(Connection connection, int limit, int offset) throws SQLException {
        try (var statement = connection.prepareStatement("SELECT id, code, name FROM warehouses ORDER BY id LIMIT ? OFFSET ?")) {
            statement.setInt(1, limit);
            statement.setInt(2, offset);
            try (var row = statement.executeQuery()) {
                List<Warehouse> values = new ArrayList<>();
                while (row.next()) values.add(map(row));
                return List.copyOf(values);
            }
        }
    }

    private Warehouse map(ResultSet row) throws SQLException {
        return new Warehouse(row.getLong("id"), row.getString("code"), row.getString("name"));
    }
}

