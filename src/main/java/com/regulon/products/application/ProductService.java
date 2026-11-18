package com.regulon.products.application;

import com.regulon.products.domain.Product;
import com.regulon.products.domain.ProductVariant;
import com.regulon.products.persistence.ProductRepository;
import com.regulon.products.persistence.ProductVariantRepository;
import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.security.application.Authorization;
import com.regulon.security.domain.Session;
import com.regulon.security.domain.Permission;
import static com.regulon.activity.persistence.ActivityRepository.record;
import java.util.List;
import java.util.Objects;
import static com.regulon.masterdata.domain.MasterDataValidation.*;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

public final class ProductService {
    private final TransactionManager transactions;
    private final Authorization authorization;
    private final ProductRepository products;
    private final ProductVariantRepository variants;

    public ProductService(TransactionManager transactions, Authorization authorization,
                          ProductRepository products, ProductVariantRepository variants) {
        this.transactions = Objects.requireNonNull(transactions);
        this.authorization = Objects.requireNonNull(authorization);
        this.products = Objects.requireNonNull(products);
        this.variants = Objects.requireNonNull(variants);
    }

    public Product create(Session session, String code, String name) {
        var draft = new Product(0,code,name);
        return transactions.inTransaction(connection -> {
            long actor=authorization.require(connection,session,Permission.MANAGE_PRODUCTS);
            var result=products.insert(connection,draft);record(connection,actor,"Products","CREATED",result.code(),"Record #"+result.id());return result;
        });
    }

    public Product update(Session session, long id, String code, String name) {
        var value = new Product(id(id),code,name);
        return transactions.inTransaction(connection -> {
            long actor=authorization.require(connection,session,Permission.MANAGE_PRODUCTS);
            var result=products.update(connection,value);record(connection,actor,"Products","UPDATED",result.code(),"Record #"+result.id());return result;
        });
    }

    public Product get(Session session, long id) {
        id(id);
        return transactions.inTransaction(connection -> {
            authorization.require(connection,session,Permission.READ_MASTER_DATA);
            return products.find(connection,id).orElseThrow(() -> missing("Product"));
        });
    }

    public List<Product> list(Session session) { return list(session,100,0); }

    public List<Product> list(Session session,int limit,int offset) {
        page(limit,offset);
        return transactions.inTransaction(connection -> {
            authorization.require(connection,session,Permission.READ_MASTER_DATA);
            return products.list(connection,limit,offset);
        });
    }

    public ProductVariant createVariant(Session session,long productId,String sku,String size,String color) {
        var draft = new ProductVariant(0,productId,sku,size,color);
        return transactions.inTransaction(connection -> {
            long actor=authorization.require(connection,session,Permission.MANAGE_PRODUCTS);
            products.find(connection,productId).orElseThrow(() -> missing("Product"));
            var result=variants.insert(connection,draft);record(connection,actor,"Products","VARIANT_CREATED",result.sku(),"Record #"+result.id());return result;
        });
    }

    public ProductVariant updateVariant(Session session,long id,String sku,String size,String color) {
        id(id);
        return transactions.inTransaction(connection -> {
            long actor=authorization.require(connection,session,Permission.MANAGE_PRODUCTS);
            var existing=variants.find(connection,id).orElseThrow(() -> missing("Product variant"));
            var updated=new ProductVariant(id,existing.productId(),sku,size,color);
            var result=variants.update(connection,updated);
            record(connection,actor,"Products","VARIANT_UPDATED",result.sku(),"Record #"+result.id());
            return result;
        });
    }

    public ProductVariant getVariant(Session session,long id) {
        id(id);
        return transactions.inTransaction(connection -> {
            authorization.require(connection,session,Permission.READ_MASTER_DATA);
            return variants.find(connection,id).orElseThrow(() -> missing("Product variant"));
        });
    }

    public List<ProductVariant> listVariants(Session session,long productId) { return listVariants(session,productId,100,0); }

    public List<ProductVariant> listVariants(Session session,long productId,int limit,int offset) {
        id(productId);
        page(limit,offset);
        return transactions.inTransaction(connection -> {
            authorization.require(connection,session,Permission.READ_MASTER_DATA);
            products.find(connection,productId).orElseThrow(() -> missing("Product"));
            return variants.list(connection,productId,limit,offset);
        });
    }
}
