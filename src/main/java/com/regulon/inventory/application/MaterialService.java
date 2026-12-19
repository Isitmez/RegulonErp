package com.regulon.inventory.application;

import com.regulon.inventory.domain.*;
import com.regulon.inventory.persistence.MaterialRepository;
import com.regulon.inventory.persistence.MaterialSpecRepository;
import com.regulon.masterdata.persistence.ReferenceDataRepository;
import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import java.util.Map;
import java.util.Optional;
import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.security.application.Authorization;
import com.regulon.security.domain.Session;
import com.regulon.security.domain.Permission;
import static com.regulon.activity.persistence.ActivityRepository.record;
import java.util.List;
import java.util.Objects;
import static com.regulon.masterdata.domain.MasterDataValidation.*;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

public final class MaterialService implements MaterialServiceApi {
    private final TransactionManager transactions;
    private final Authorization authorization;
    private final MaterialRepository repository;
    private final MaterialSpecRepository specs;
    private final ReferenceDataRepository palette;

    public MaterialService(TransactionManager transactions, Authorization authorization, MaterialRepository repository,
                           MaterialSpecRepository specs, ReferenceDataRepository palette) {
        this.transactions = Objects.requireNonNull(transactions);
        this.authorization = Objects.requireNonNull(authorization);
        this.repository = Objects.requireNonNull(repository);
        this.specs = Objects.requireNonNull(specs);
        this.palette = Objects.requireNonNull(palette);
    }

    /** Links a material to a palette colour, or removes the link with {@code null}. */
    public void setColor(Session session, long materialId, Long colorId) {
        id(materialId); if (colorId != null) id(colorId);
        transactions.inTransaction(connection -> {
            long actor = authorization.require(connection, session, Permission.MANAGE_MATERIALS);
            var material = repository.find(connection, materialId).orElseThrow(() -> missing("Material"));
            String name = colorId == null ? "none" : palette.color(connection, colorId).orElseThrow(() -> missing("Colour")).code();
            specs.setColor(connection, materialId, colorId);
            record(connection, actor, "Materials", "COLOUR_SET", material.code(), name);
            return null;
        });
    }

    /** Material id → palette colour id for materials linked to a colour. */
    public Map<Long, Long> colors(Session session) {
        return transactions.inTransaction(connection -> {
            authorization.require(connection, session, Permission.READ_MASTER_DATA);
            return specs.colors(connection);
        });
    }

    /**
     * Creates one material per colour from a base material: code {@code BASE-COLOR}, the same unit and textile card
     * (colour reference = colour name) and a palette link. Any existing code fails the whole operation.
     */
    public List<Material> generateColorways(Session session, long baseMaterialId, List<Long> colorIds) {
        id(baseMaterialId);
        if (colorIds == null || colorIds.isEmpty() || colorIds.size() > 100) invalid("Choose 1 to 100 colours");
        var ids = new java.util.LinkedHashSet<Long>();
        for (var colorId : colorIds) { if (colorId == null) invalid("Colour is required"); ids.add(id(colorId)); }
        return transactions.inTransaction(connection -> {
            long actor = authorization.require(connection, session, Permission.MANAGE_MATERIALS);
            var base = repository.find(connection, baseMaterialId).orElseThrow(() -> missing("Material"));
            var spec = specs.find(connection, baseMaterialId);
            var created = new java.util.ArrayList<Material>();
            for (long colorId : ids) {
                var color = palette.color(connection, colorId).orElseThrow(() -> missing("Colour"));
                String code = (base.code() + "-" + color.code()).replaceAll("[^A-Z0-9._-]", "");
                if (code.length() > 64) invalid("Colourway code " + code + " is longer than 64 characters");
                String name = base.name() + " · " + color.name();
                if (name.length() > 200) name = name.substring(0, 200);
                Material material;
                try {
                    material = repository.insert(connection, new Material(0, code, name, base.unit()));
                } catch (RegulonException failure) {
                    if (failure.code() == ErrorCode.DUPLICATE_OPERATION)
                        throw new RegulonException(ErrorCode.DUPLICATE_OPERATION, "Material " + code + " already exists", failure);
                    throw failure;
                }
                if (spec.isPresent()) {
                    var s = spec.get();
                    specs.save(connection, new MaterialSpec(material.id(), s.category(), s.construction(), s.structure(), s.gsm(), s.widthMm(),
                            s.shrinkLengthPm(), s.shrinkWidthPm(), color.name(), s.notes(), s.composition()));
                }
                specs.setColor(connection, material.id(), colorId);
                created.add(material);
            }
            record(connection, actor, "Materials", "COLOURWAYS_CREATED", base.code(), created.size() + " colour(s)");
            return List.copyOf(created);
        });
    }

    public Material create(Session session, String code, String name, MaterialUnit unit) {
        var draft = new Material(0, code, name, unit);
        return transactions.inTransaction(connection -> {
            long actor=authorization.require(connection, session, Permission.MANAGE_MATERIALS);
            var result=repository.insert(connection, draft);
            record(connection,actor,"Materials","CREATED",result.code(),"Record #"+result.id());
            return result;
        });
    }

    public Material update(Session session, long id, String code, String name, MaterialUnit unit) {
        var value = new Material(id(id), code, name, unit);
        return transactions.inTransaction(connection -> {
            long actor=authorization.require(connection, session, Permission.MANAGE_MATERIALS);
            var previous = repository.find(connection, id).orElseThrow(() -> missing("Material"));
            if (previous.unit() != value.unit() && repository.hasUsage(connection,id)) {
                throw new com.regulon.common.domain.RegulonException(com.regulon.common.domain.ErrorCode.BUSINESS_RULE,
                        "Material unit cannot change after use in stock, BOM or purchasing");
            }
            var spec = specs.find(connection, id);
            if (value.unit() == MaterialUnit.PIECE && spec.isPresent() && spec.get().category() == MaterialCategory.FABRIC) {
                throw new RegulonException(ErrorCode.BUSINESS_RULE, "A fabric must be measured in metres or kilograms");
            }
            var result=repository.update(connection, value);
            record(connection,actor,"Materials","UPDATED",result.code(),"Record #"+result.id());
            return result;
        });
    }

    public Material get(Session session, long id) {
        id(id);
        return transactions.inTransaction(connection -> {
            authorization.require(connection, session, Permission.READ_MASTER_DATA);
            return repository.find(connection, id).orElseThrow(() -> missing("Material"));
        });
    }

    public List<Material> list(Session session) {
        return list(session, 100, 0);
    }

    public List<Material> list(Session session, int limit, int offset) {
        page(limit, offset);
        return transactions.inTransaction(connection -> {
            authorization.require(connection, session, Permission.READ_MASTER_DATA);
            return repository.list(connection, limit, offset);
        });
    }

    /** Inserts or replaces the textile card of a material. Fabrics must use metres or kilograms. */
    public MaterialSpec saveSpec(Session session, MaterialSpec spec) {
        Objects.requireNonNull(spec, "spec");
        return transactions.inTransaction(connection -> {
            long actor = authorization.require(connection, session, Permission.MANAGE_MATERIALS);
            var material = repository.find(connection, spec.materialId()).orElseThrow(() -> missing("Material"));
            if (spec.category() == MaterialCategory.FABRIC && material.unit() == MaterialUnit.PIECE)
                throw new RegulonException(ErrorCode.BUSINESS_RULE, "A fabric must be measured in metres or kilograms");
            specs.save(connection, spec);
            record(connection, actor, "Materials", "SPEC_SAVED", material.code(), spec.category().name());
            return specs.find(connection, spec.materialId()).orElseThrow();
        });
    }

    public Optional<MaterialSpec> spec(Session session, long materialId) {
        id(materialId);
        return transactions.inTransaction(connection -> {
            authorization.require(connection, session, Permission.READ_MASTER_DATA);
            return specs.find(connection, materialId);
        });
    }

    /** All textile cards keyed by material id. */
    public Map<Long, MaterialSpec> specs(Session session) {
        return transactions.inTransaction(connection -> {
            authorization.require(connection, session, Permission.READ_MASTER_DATA);
            return specs.all(connection);
        });
    }
}
