package com.regulon.products.application;

import com.regulon.products.domain.*;
import java.util.*;
import com.regulon.security.domain.Session;
import java.util.List;

public interface ProductServiceApi {
    byte[] photo(Session session, long productId);
    void setPhoto(Session session, long productId, byte[] photo);
    Product create(Session session, String code, String name);
    Product update(Session session, long id, String code, String name);
    Product get(Session session, long id);
    List<Product> list(Session session);
    List<Product> list(Session session,int limit,int offset);
    ProductVariant createVariant(Session session,long productId,String sku,String size,String color);
    ProductVariant getVariant(Session session,long id);
    List<ProductVariant> listVariants(Session session,long productId);
    List<ProductVariant> listVariants(Session session,long productId,int limit,int offset);
    ProductSpec saveSpec(Session session, ProductSpec spec);
    Optional<ProductSpec> spec(Session session, long productId);
    Map<Long, ProductSpec> specs(Session session);
    List<MeasurementRow> saveMeasurements(Session session, long productId, List<MeasurementRow> rows);
    List<MeasurementRow> measurements(Session session, long productId);
    List<ProductVariant> generateVariants(Session session, long productId, List<String> sizes, List<Long> colorIds);
}
