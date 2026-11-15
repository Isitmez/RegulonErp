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
public final class MaterialRepository {
    public boolean hasUsage(Connection connection, long materialId) throws SQLException {
        try (var statement = connection.prepareStatement("""
                SELECT EXISTS(SELECT 1 FROM stock_lots WHERE material_id=?)
                    OR EXISTS(SELECT 1 FROM bom_components WHERE material_id=?)
                    OR EXISTS(SELECT 1 FROM purchase_order_lines WHERE material_id=?)
                """)) {
            statement.setLong(1,materialId);statement.setLong(2,materialId);statement.setLong(3,materialId);
            try(var row=statement.executeQuery()) {row.next();return row.getBoolean(1);}
        }
    }

    public Material insert(Connection connection, Material value) throws SQLException {
        try (var statement = connection.prepareStatement("INSERT INTO materials(code, name, unit) VALUES (?, ?, ?)")) {
            statement.setString(1, value.code());
            statement.setString(2, value.name());
            statement.setString(3, value.unit().name());
            statement.executeUpdate();
            return find(connection, lastId(connection)).orElseThrow(() -> new SQLException("Inserted record missing"));
        } catch (SQLException exception) {
            throw translate(exception);
        }
    }

    public Material update(Connection connection, Material value) throws SQLException {
        try (var statement = connection.prepareStatement("UPDATE materials SET code=?, name=?, unit=? WHERE id=?")) {
            statement.setString(1, value.code());
            statement.setString(2, value.name());
            statement.setString(3, value.unit().name());
            statement.setLong(4, value.id());
            if (statement.executeUpdate() != 1) throw missing("Material");
            return value;
        } catch (SQLException exception) {
            throw translate(exception);
        }
    }

    public Optional<Material> find(Connection connection, long id) throws SQLException {
        try (var statement = connection.prepareStatement("SELECT id, code, name, unit FROM materials WHERE id=?")) {
            statement.setLong(1, id);
            try (var row = statement.executeQuery()) {
                return row.next() ? Optional.of(map(row)) : Optional.empty();
            }
        }
    }

    public List<Material> list(Connection connection, int limit, int offset) throws SQLException {
        try (var statement = connection.prepareStatement("SELECT id, code, name, unit FROM materials ORDER BY id LIMIT ? OFFSET ?")) {
            statement.setInt(1, limit);
            statement.setInt(2, offset);
            try (var row = statement.executeQuery()) {
                List<Material> values = new ArrayList<>();
                while (row.next()) values.add(map(row));
                return List.copyOf(values);
            }
        }
    }

    private Material map(ResultSet row) throws SQLException {
        return new Material(row.getLong("id"), row.getString("code"), row.getString("name"), MaterialUnit.valueOf(row.getString("unit")));
    }
}

