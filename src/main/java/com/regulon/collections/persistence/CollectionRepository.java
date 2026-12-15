package com.regulon.collections.persistence;

import com.regulon.collections.domain.GarmentModel;
import com.regulon.collections.domain.ProductCollection;
import com.regulon.common.infrastructure.database.Sql;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

/** Seasonal collections and garment models. Uses the caller's connection without owning its lifecycle. */
public final class CollectionRepository {

    /** A model may point at a collection and a product; both must exist when given. */
    public void checkReferences(Connection c, GarmentModel m) throws SQLException {
        if (m.collectionId() != null && findCollection(c, m.collectionId()).isEmpty()) throw missing("Collection");
        if (m.productId() != null && !Sql.exists(c, "SELECT 1 FROM products WHERE id=?", m.productId())) throw missing("Product");
    }

    // ------------------------------------------------------------------ collections

    /** Inserts when {@code id == 0}, otherwise updates. */
    public ProductCollection saveCollection(Connection c, ProductCollection v) throws SQLException {
        long id = v.id();
        if (id == 0) id = Sql.insert(c, "INSERT INTO product_collections(code, name, season) VALUES (?, ?, ?)", v.code(), v.name(), v.season());
        else if (Sql.update(c, "UPDATE product_collections SET code=?, name=?, season=? WHERE id=?", v.code(), v.name(), v.season(), id) != 1) throw missing("Collection");
        return findCollection(c, id).orElseThrow(() -> missing("Collection"));
    }

    public Optional<ProductCollection> findCollection(Connection c, long id) throws SQLException {
        return Sql.one(c, "SELECT * FROM product_collections WHERE id=?", CollectionRepository::mapCollection, id);
    }

    public List<ProductCollection> listCollections(Connection c, int limit, int offset) throws SQLException {
        return Sql.list(c, "SELECT * FROM product_collections ORDER BY id LIMIT ? OFFSET ?", CollectionRepository::mapCollection, limit, offset);
    }

    // ------------------------------------------------------------------ models

    /** Inserts when {@code id == 0}, otherwise updates. */
    public GarmentModel saveModel(Connection c, GarmentModel v) throws SQLException {
        long id = v.id();
        if (id == 0) id = Sql.insert(c, "INSERT INTO garment_models(code, name, collection_id, product_id, technical_notes) VALUES (?, ?, ?, ?, ?)",
                v.code(), v.name(), v.collectionId(), v.productId(), v.technicalNotes());
        else if (Sql.update(c, "UPDATE garment_models SET code=?, name=?, collection_id=?, product_id=?, technical_notes=? WHERE id=?",
                v.code(), v.name(), v.collectionId(), v.productId(), v.technicalNotes(), id) != 1) throw missing("Model");
        return findModel(c, id).orElseThrow(() -> missing("Model"));
    }

    public Optional<GarmentModel> findModel(Connection c, long id) throws SQLException {
        return Sql.one(c, "SELECT * FROM garment_models WHERE id=?", CollectionRepository::mapModel, id);
    }

    public List<GarmentModel> listModels(Connection c, int limit, int offset) throws SQLException {
        return Sql.list(c, "SELECT * FROM garment_models ORDER BY id LIMIT ? OFFSET ?", CollectionRepository::mapModel, limit, offset);
    }

    /** Every model with its product card's range and open demand, by collection then code. */
    public List<com.regulon.collections.domain.ModelView> modelViews(Connection c) throws SQLException {
        return Sql.list(c, """
                SELECT m.*, p.code AS product_code, p.name AS product_name,
                       (SELECT count(*) FROM product_variants v WHERE v.product_id=m.product_id) AS variants,
                       (SELECT count(DISTINCT upper(v.size)) FROM product_variants v WHERE v.product_id=m.product_id) AS sizes,
                       (SELECT count(DISTINCT upper(v.color)) FROM product_variants v WHERE v.product_id=m.product_id) AS colours,
                       coalesce((SELECT sum(l.quantity) FROM order_lines l JOIN product_variants v ON v.id=l.variant_id JOIN customer_orders o ON o.id=l.order_id
                                 WHERE v.product_id=m.product_id AND o.status IN ('CONFIRMED', 'IN_PRODUCTION', 'PARTIALLY_FULFILLED')), 0) AS open_pieces,
                       (SELECT count(DISTINCT o.id) FROM order_lines l JOIN product_variants v ON v.id=l.variant_id JOIN customer_orders o ON o.id=l.order_id
                                 WHERE v.product_id=m.product_id AND o.status IN ('CONFIRMED', 'IN_PRODUCTION', 'PARTIALLY_FULFILLED')) AS open_orders,
                       coalesce((SELECT sum(i.quantity) FROM shipment_items i JOIN shipments s ON s.id=i.shipment_id AND s.status='POSTED'
                                 JOIN finished_stock f ON f.id=i.finished_stock_id JOIN product_variants v ON v.id=f.variant_id WHERE v.product_id=m.product_id), 0) AS shipped
                FROM garment_models m LEFT JOIN products p ON p.id=m.product_id LEFT JOIN product_collections pc ON pc.id=m.collection_id
                ORDER BY pc.id IS NULL, pc.code, m.code""",
                r -> new com.regulon.collections.domain.ModelView(mapModel(r), r.getString("product_code"), r.getString("product_name"),
                        r.getInt("variants"), r.getInt("sizes"), r.getInt("colours"), r.getLong("open_pieces"), r.getInt("open_orders"), r.getLong("shipped")));
    }

    private static ProductCollection mapCollection(ResultSet r) throws SQLException {
        return new ProductCollection(r.getLong("id"), r.getString("code"), r.getString("name"), r.getString("season"));
    }

    private static GarmentModel mapModel(ResultSet r) throws SQLException {
        return new GarmentModel(r.getLong("id"), r.getString("code"), r.getString("name"), Sql.nullableLong(r, "collection_id"),
                Sql.nullableLong(r, "product_id"), r.getString("technical_notes"));
    }
}
