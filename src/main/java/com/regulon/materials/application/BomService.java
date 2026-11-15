package com.regulon.materials.application;

import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.inventory.domain.MaterialUnit;
import com.regulon.inventory.persistence.MaterialRepository;
import com.regulon.materials.domain.*;
import com.regulon.materials.persistence.BomRepository;
import com.regulon.products.persistence.ProductVariantRepository;
import com.regulon.security.application.Authorization;
import com.regulon.security.domain.Permission;
import com.regulon.security.domain.Session;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import static com.regulon.masterdata.domain.MasterDataValidation.*;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

public final class BomService {
    private final TransactionManager transactions;
    private final Authorization authorization;
    private final BomRepository boms;
    private final ProductVariantRepository variants;
    private final MaterialRepository materials;

    public BomService(TransactionManager transactions,Authorization authorization,BomRepository boms,
                      ProductVariantRepository variants,MaterialRepository materials) {
        this.transactions=Objects.requireNonNull(transactions); this.authorization=Objects.requireNonNull(authorization);
        this.boms=Objects.requireNonNull(boms); this.variants=Objects.requireNonNull(variants); this.materials=Objects.requireNonNull(materials);
    }

    public BomVersion createVersion(Session session,long variantId,String version,List<BomComponentInput> input) {
        id(variantId); String label=code(version);
        if(input==null || input.isEmpty() || input.size()>1000 || input.stream().anyMatch(Objects::isNull)) invalid("BOM must contain 1 to 1000 components");
        List<BomComponentInput> components=List.copyOf(input); var ids=new HashSet<Long>();
        for(var component:components) if(!ids.add(component.materialId())) invalid("A material can occur only once in a BOM version");
        return transactions.inTransaction(c -> {
            long actor=authorization.require(c,session,Permission.MANAGE_BOM);
            variants.find(c,variantId).orElseThrow(() -> missing("Product variant"));
            for(var component:components) {
                var material=materials.find(c,component.materialId()).orElseThrow(() -> missing("Material"));
                if(material.unit()==MaterialUnit.PIECE && component.quantityPerUnit()%1000!=0) invalid("PIECE material quantities must be whole pieces");
            }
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
}
