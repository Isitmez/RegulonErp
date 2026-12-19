package com.regulon.collections.application;

import com.regulon.collections.domain.GarmentModel;
import com.regulon.collections.domain.ProductCollection;
import com.regulon.collections.persistence.CollectionRepository;
import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.security.application.Authorization;
import com.regulon.security.domain.Permission;
import com.regulon.security.domain.Session;
import java.util.List;
import java.util.Objects;
import static com.regulon.activity.persistence.ActivityRepository.record;
import static com.regulon.masterdata.domain.MasterDataValidation.*;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

/** Seasonal collections and garment models (optionally linked to a collection and a product card). */
public final class CollectionService implements CollectionServiceApi {
    private final TransactionManager tx;
    private final Authorization auth;
    private final CollectionRepository repository;

    public CollectionService(TransactionManager tx, Authorization auth, CollectionRepository repository) {
        this.tx = Objects.requireNonNull(tx);
        this.auth = Objects.requireNonNull(auth);
        this.repository = Objects.requireNonNull(repository);
    }

    // ------------------------------------------------------------------ collections

    public ProductCollection createCollection(Session s, String code, String name, String season) {
        return save(s, new ProductCollection(0, code, name, season));
    }

    public ProductCollection updateCollection(Session s, long id, String code, String name, String season) {
        return save(s, new ProductCollection(id(id), code, name, season));
    }

    private ProductCollection save(Session s, ProductCollection value) {
        return tx.inTransaction(c -> {
            long actor = auth.require(c, s, Permission.MANAGE_PRODUCTS);
            var result = repository.saveCollection(c, value);
            record(c, actor, "Collections", value.id() == 0 ? "CREATED" : "UPDATED", result.code(), "Collection #" + result.id());
            return result;
        });
    }

    public ProductCollection getCollection(Session s, long id) {
        id(id);
        return tx.inTransaction(c -> {
            auth.require(c, s, Permission.READ_MASTER_DATA);
            return repository.findCollection(c, id).orElseThrow(() -> missing("Collection"));
        });
    }

    public List<ProductCollection> listCollections(Session s, int limit, int offset) {
        page(limit, offset);
        return tx.inTransaction(c -> {
            auth.require(c, s, Permission.READ_MASTER_DATA);
            return repository.listCollections(c, limit, offset);
        });
    }

    // ------------------------------------------------------------------ models

    public GarmentModel createModel(Session s, String code, String name, Long collectionId, Long productId, String technicalNotes) {
        return save(s, new GarmentModel(0, code, name, collectionId, productId, technicalNotes));
    }

    public GarmentModel updateModel(Session s, long id, String code, String name, Long collectionId, Long productId, String technicalNotes) {
        return save(s, new GarmentModel(id(id), code, name, collectionId, productId, technicalNotes));
    }

    private GarmentModel save(Session s, GarmentModel value) {
        return tx.inTransaction(c -> {
            long actor = auth.require(c, s, Permission.MANAGE_PRODUCTS);
            repository.checkReferences(c, value);
            var result = repository.saveModel(c, value);
            record(c, actor, "Models", value.id() == 0 ? "CREATED" : "UPDATED", result.code(),
                    "Model #" + result.id() + "; collection #" + result.collectionId() + "; product #" + result.productId());
            return result;
        });
    }

    public GarmentModel getModel(Session s, long id) {
        id(id);
        return tx.inTransaction(c -> {
            auth.require(c, s, Permission.READ_MASTER_DATA);
            return repository.findModel(c, id).orElseThrow(() -> missing("Model"));
        });
    }

    public List<GarmentModel> listModels(Session s, int limit, int offset) {
        page(limit, offset);
        return tx.inTransaction(c -> {
            auth.require(c, s, Permission.READ_MASTER_DATA);
            return repository.listModels(c, limit, offset);
        });
    }

    /** Models with their product card's size/colour range and open order demand. */
    public List<com.regulon.collections.domain.ModelView> modelViews(Session s) {
        return tx.inTransaction(c -> {
            auth.require(c, s, Permission.READ_MASTER_DATA);
            return repository.modelViews(c);
        });
    }
}
