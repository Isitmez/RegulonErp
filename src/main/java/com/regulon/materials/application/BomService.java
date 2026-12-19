package com.regulon.materials.application;

import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.inventory.domain.MaterialUnit;
import com.regulon.inventory.persistence.MaterialRepository;
import com.regulon.materials.domain.*;
import com.regulon.materials.persistence.BomRepository;
import com.regulon.products.persistence.ProductVariantRepository;
import com.regulon.products.persistence.ProductRepository;
import com.regulon.products.persistence.ProductSpecRepository;
import com.regulon.masterdata.domain.SizeSet;
import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import com.regulon.security.application.Authorization;
import com.regulon.security.domain.Permission;
import com.regulon.security.domain.Session;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import static com.regulon.masterdata.domain.MasterDataValidation.*;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

public final class BomService implements BomServiceApi {
    private final TransactionManager transactions;
    private final Authorization authorization;
    private final BomRepository boms;
    private final ProductVariantRepository variants;
    private final MaterialRepository materials;
    private final ProductRepository products;
    private final ProductSpecRepository productSpecs;

    public BomService(TransactionManager transactions,Authorization authorization,BomRepository boms,
                      ProductVariantRepository variants,MaterialRepository materials,
                      ProductRepository products,ProductSpecRepository productSpecs) {
        this.transactions=Objects.requireNonNull(transactions); this.authorization=Objects.requireNonNull(authorization);
        this.boms=Objects.requireNonNull(boms); this.variants=Objects.requireNonNull(variants); this.materials=Objects.requireNonNull(materials);
        this.products=Objects.requireNonNull(products); this.productSpecs=Objects.requireNonNull(productSpecs);
    }

    public BomVersion createVersion(Session session,long variantId,String version,List<BomComponentInput> input) {
        id(variantId); String label=code(version);
        if(input==null || input.isEmpty() || input.size()>1000 || input.stream().anyMatch(Objects::isNull)) invalid("BOM must contain 1 to 1000 components");
        List<BomComponentInput> components=List.copyOf(input); var ids=new HashSet<Long>();
        for(var component:components) if(!ids.add(component.materialId())) invalid("A material can occur only once in a BOM version");
        return transactions.inTransaction(c -> {
            long actor=authorization.require(c,session,Permission.MANAGE_BOM);
            variants.find(c,variantId).orElseThrow(() -> missing("Product variant"));
            checkComponents(c,components);
            return boms.insert(c,variantId,label,actor,components);
        });
    }

    public BomVersion get(Session session,long versionId) {
        id(versionId); return transactions.inTransaction(c -> {
            authorization.require(c,session,Permission.READ_OPERATIONS);
            return boms.find(c,versionId).orElseThrow(() -> missing("BOM version"));
        });
    }

    public List<BomVersion> list(Session session,long variantId) { return list(session,variantId,100,0); }
    public List<BomVersion> list(Session session,long variantId,int limit,int offset) {
        id(variantId); page(limit,offset);
        return transactions.inTransaction(c -> {
            authorization.require(c,session,Permission.READ_OPERATIONS);
            variants.find(c,variantId).orElseThrow(() -> missing("Product variant"));
            return boms.list(c,variantId,limit,offset);
        });
    }

    /**
     * Creates one BOM version per variant of the product: the main fabric from the product card at the quantity given
     * for the variant's size (thousandths, case-insensitive size keys) plus the shared components. All or nothing.
     */
    public List<BomVersion> generateForProduct(Session session,long productId,String version,Map<String,Long> fabricPerSize,
                                               List<BomComponentInput> shared) {
        id(productId); String label=code(version);
        if(fabricPerSize==null || fabricPerSize.isEmpty()) invalid("Enter the fabric consumption for each size");
        var perSize=new HashMap<String,Long>();
        for(var entry:fabricPerSize.entrySet()) {
            if(entry.getValue()==null || entry.getValue()<=0) invalid("Fabric consumption must be positive");
            if(perSize.put(SizeSet.label(entry.getKey()),entry.getValue())!=null) invalid("Size "+entry.getKey()+" occurs more than once");
        }
        var extras=shared==null?List.<BomComponentInput>of():List.copyOf(shared);
        if(extras.size()>999) invalid("A recipe can contain up to 999 shared components");
        var ids=new HashSet<Long>();
        for(var component:extras) if(!ids.add(component.materialId())) invalid("A material can occur only once in a BOM version");
        return transactions.inTransaction(c -> {
            long actor=authorization.require(c,session,Permission.MANAGE_BOM);
            products.find(c,productId).orElseThrow(() -> missing("Product"));
            var spec=productSpecs.find(c,productId);
            if(spec.isEmpty() || spec.get().mainFabricId()==null) throw rule("Set the main fabric on the product's technical card first");
            long fabric=spec.get().mainFabricId();
            if(ids.contains(fabric)) invalid("The main fabric is added from the size table; remove it from the shared components");
            var all=variants.list(c,productId,Integer.MAX_VALUE,0);
            if(all.isEmpty()) throw rule("The product has no variants yet");
            checkComponents(c,extras);
            var created=new ArrayList<BomVersion>();
            for(var variant:all) {
                Long quantity=perSize.get(variant.size());
                if(quantity==null) throw rule("No fabric consumption entered for size "+variant.size());
                if(boms.versionExists(c,variant.id(),label))
                    throw new RegulonException(ErrorCode.DUPLICATE_OPERATION,"Variant "+variant.sku()+" already has recipe version "+label);
                var components=new ArrayList<BomComponentInput>(); components.add(new BomComponentInput(fabric,quantity)); components.addAll(extras);
                checkComponents(c,List.of(components.getFirst()));
                created.add(boms.insert(c,variant.id(),label,actor,components));
            }
            return List.copyOf(created);
        });
    }

    private void checkComponents(Connection c,List<BomComponentInput> components) throws SQLException {
        for(var component:components) {
            var material=materials.find(c,component.materialId()).orElseThrow(() -> missing("Material"));
            if(material.unit()==MaterialUnit.PIECE && component.quantityPerUnit()%1000!=0) invalid("PIECE material quantities must be whole pieces");
        }
    }

    private static RegulonException rule(String message) { return new RegulonException(ErrorCode.BUSINESS_RULE,message); }
}
