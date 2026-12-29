package com.regulon.collections.application;

import com.regulon.collections.domain.GarmentModel;
import com.regulon.collections.domain.ProductCollection;
import com.regulon.security.domain.Session;
import java.util.List;

public interface CollectionServiceApi {
    ProductCollection createCollection(Session s, String code, String name, String season);
    ProductCollection updateCollection(Session s, long id, String code, String name, String season);
    ProductCollection getCollection(Session s, long id);
    List<ProductCollection> listCollections(Session s, int limit, int offset);
    GarmentModel createModel(Session s, String code, String name, Long collectionId, Long productId, String technicalNotes);
    GarmentModel updateModel(Session s, long id, String code, String name, Long collectionId, Long productId, String technicalNotes);
    GarmentModel getModel(Session s, long id);
    List<GarmentModel> listModels(Session s, int limit, int offset);
    List<com.regulon.collections.domain.ModelView> modelViews(Session s);
}
