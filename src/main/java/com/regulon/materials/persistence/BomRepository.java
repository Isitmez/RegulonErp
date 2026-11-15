package com.regulon.materials.persistence;

import com.regulon.materials.domain.*;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.*;

public final class BomRepository {
    public BomVersion insert(Connection c,long variantId,String version,long actor,List<BomComponentInput> components) throws SQLException {
        long id;
        try (var s=c.prepareStatement("INSERT INTO bom_versions(variant_id,version,created_by) VALUES (?,?,?)")) {
            s.setLong(1,variantId); s.setString(2,version); s.setLong(3,actor); s.executeUpdate(); id=lastId(c);
        } catch (SQLException e) { throw translate(e); }
        try (var s=c.prepareStatement("INSERT INTO bom_components(bom_version_id,material_id,quantity_per_unit) VALUES (?,?,?)")) {
            for (BomComponentInput component:components) {
                s.setLong(1,id); s.setLong(2,component.materialId()); s.setLong(3,component.quantityPerUnit()); s.addBatch();
            }
            s.executeBatch();
        }
        return find(c,id).orElseThrow(() -> new SQLException("Inserted BOM missing"));
    }

    public Optional<BomVersion> find(Connection c,long id) throws SQLException {
        try (var s=c.prepareStatement("SELECT * FROM bom_versions WHERE id=?")) {
            s.setLong(1,id);
            try (var r=s.executeQuery()) {
                if (!r.next()) return Optional.empty();
                return Optional.of(new BomVersion(id,r.getLong("variant_id"),r.getString("version"),
                        r.getLong("created_by"),r.getString("created_at"),components(c,id)));
            }
        }
    }

    public List<BomVersion> list(Connection c,long variantId,int limit,int offset) throws SQLException {
        List<Long> ids=new ArrayList<>();
        try (var s=c.prepareStatement("SELECT id FROM bom_versions WHERE variant_id=? ORDER BY id LIMIT ? OFFSET ?")) {
            s.setLong(1,variantId); s.setInt(2,limit); s.setInt(3,offset);
            try (var r=s.executeQuery()) { while(r.next()) ids.add(r.getLong(1)); }
        }
        List<BomVersion> values=new ArrayList<>();
        for(long id:ids) values.add(find(c,id).orElseThrow(() -> new SQLException("BOM missing")));
        return List.copyOf(values);
    }

    private List<BomComponentInput> components(Connection c,long versionId) throws SQLException {
        try(var s=c.prepareStatement("SELECT material_id,quantity_per_unit FROM bom_components WHERE bom_version_id=? ORDER BY material_id")) {
            s.setLong(1,versionId); List<BomComponentInput> values=new ArrayList<>();
            try(var r=s.executeQuery()) { while(r.next()) values.add(new BomComponentInput(r.getLong(1),r.getLong(2))); }
            return List.copyOf(values);
        }
    }
}
