package com.regulon.masterdata.persistence;

import com.regulon.common.infrastructure.database.Sql;
import com.regulon.masterdata.domain.Color;
import com.regulon.masterdata.domain.SizeSet;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

/** Colours and size sets. Uses the caller's transaction connection and never commits or closes it. */
public final class ReferenceDataRepository {
    private static final String COLOR = "SELECT id, code, name, pantone, hex FROM colors";

    public Color insertColor(Connection c, Color value) throws SQLException {
        long id = Sql.insert(c, "INSERT INTO colors(code, name, pantone, hex) VALUES (?, ?, ?, ?)",
                value.code(), value.name(), value.pantone(), value.hex());
        return color(c, id).orElseThrow(() -> new SQLException("Inserted colour missing"));
    }

    public Color updateColor(Connection c, Color value) throws SQLException {
        if (Sql.update(c, "UPDATE colors SET code=?, name=?, pantone=?, hex=? WHERE id=?",
                value.code(), value.name(), value.pantone(), value.hex(), value.id()) != 1) throw missing("Colour");
        return value;
    }

    public Optional<Color> color(Connection c, long id) throws SQLException {
        return Sql.one(c, COLOR + " WHERE id=?", ReferenceDataRepository::mapColor, id);
    }

    public List<Color> colors(Connection c) throws SQLException {
        return Sql.list(c, COLOR + " ORDER BY code", ReferenceDataRepository::mapColor);
    }

    public SizeSet insertSizeSet(Connection c, SizeSet value) throws SQLException {
        long id = Sql.insert(c, "INSERT INTO size_sets(code, name) VALUES (?, ?)", value.code(), value.name());
        writeSizes(c, id, value.sizes());
        return sizeSet(c, id).orElseThrow(() -> new SQLException("Inserted size set missing"));
    }

    /** Updates code and name; replaces labels only when {@code replaceSizes} is true. */
    public SizeSet updateSizeSet(Connection c, SizeSet value, boolean replaceSizes) throws SQLException {
        if (Sql.update(c, "UPDATE size_sets SET code=?, name=? WHERE id=?", value.code(), value.name(), value.id()) != 1)
            throw missing("Size set");
        if (replaceSizes) {
            Sql.update(c, "DELETE FROM size_set_sizes WHERE size_set_id=?", value.id());
            writeSizes(c, value.id(), value.sizes());
        }
        return sizeSet(c, value.id()).orElseThrow(() -> missing("Size set"));
    }

    public Optional<SizeSet> sizeSet(Connection c, long id) throws SQLException {
        var head = Sql.one(c, "SELECT code, name FROM size_sets WHERE id=?", r -> new String[]{r.getString(1), r.getString(2)}, id);
        if (head.isEmpty()) return Optional.empty();
        return Optional.of(new SizeSet(id, head.get()[0], head.get()[1], sizes(c, id)));
    }

    public List<SizeSet> sizeSets(Connection c) throws SQLException {
        var result = new ArrayList<SizeSet>();
        for (long id : Sql.list(c, "SELECT id FROM size_sets ORDER BY code", r -> r.getLong(1)))
            result.add(sizeSet(c, id).orElseThrow(() -> new SQLException("Size set missing")));
        return List.copyOf(result);
    }

    public boolean sizeSetInUse(Connection c, long id) throws SQLException {
        return Sql.exists(c, "SELECT 1 FROM product_specs WHERE size_set_id=?", id);
    }

    private List<String> sizes(Connection c, long id) throws SQLException {
        return Sql.list(c, "SELECT label FROM size_set_sizes WHERE size_set_id=? ORDER BY position", r -> r.getString(1), id);
    }

    private static void writeSizes(Connection c, long id, List<String> sizes) throws SQLException {
        for (int i = 0; i < sizes.size(); i++)
            Sql.update(c, "INSERT INTO size_set_sizes(size_set_id, position, label) VALUES (?, ?, ?)", id, i + 1, sizes.get(i));
    }

    private static Color mapColor(ResultSet r) throws SQLException {
        return new Color(r.getLong("id"), r.getString("code"), r.getString("name"), r.getString("pantone"), r.getString("hex"));
    }
}
