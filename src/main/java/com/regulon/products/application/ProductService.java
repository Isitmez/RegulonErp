package com.regulon.products.application;

import com.regulon.products.domain.*;
import com.regulon.products.persistence.ProductSpecRepository;
import com.regulon.inventory.domain.MaterialCategory;
import com.regulon.inventory.persistence.MaterialSpecRepository;
import com.regulon.masterdata.domain.SizeSet;
import com.regulon.masterdata.persistence.ReferenceDataRepository;
import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.*;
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

public final class ProductService implements ProductServiceApi {
    private final TransactionManager transactions;
    private final Authorization authorization;
    private final ProductRepository products;
    private final ProductVariantRepository variants;
    private final ProductSpecRepository specs;
    private final MaterialSpecRepository materialSpecs;
    private final ReferenceDataRepository reference;

    public ProductService(TransactionManager transactions, Authorization authorization,
                          ProductRepository products, ProductVariantRepository variants, ProductSpecRepository specs,
                          MaterialSpecRepository materialSpecs, ReferenceDataRepository reference) {
        this.transactions = Objects.requireNonNull(transactions);
        this.authorization = Objects.requireNonNull(authorization);
        this.products = Objects.requireNonNull(products);
        this.variants = Objects.requireNonNull(variants);
        this.specs = Objects.requireNonNull(specs);
        this.materialSpecs = Objects.requireNonNull(materialSpecs);
        this.reference = Objects.requireNonNull(reference);
    }

    public byte[] photo(Session session, long productId) {
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_MASTER_DATA);
            try (var query = c.prepareStatement("SELECT photo FROM product_photos WHERE product_id=?")) {
                query.setLong(1, productId);
                try (var result = query.executeQuery()) {
                    return result.next() ? Base64.getDecoder().decode(result.getString(1)) : null;
                }
            }
        });
    }

    public void setPhoto(Session session, long productId, byte[] photo) {
        transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.MANAGE_PRODUCTS);
            validatePhoto(photo);
            try (var update = c.prepareStatement("INSERT INTO product_photos(product_id,photo) VALUES (?,?) "
                    + "ON CONFLICT(product_id) DO UPDATE SET photo=EXCLUDED.photo")) {
                update.setLong(1, productId);
                update.setString(2, Base64.getEncoder().encodeToString(photo));
                update.executeUpdate();
            }
            return null;
        });
    }

    private static void validatePhoto(byte[] photo) {
        if (photo == null || photo.length == 0 || photo.length > 10_000_000)
            throw new IllegalArgumentException("Invalid photo size");
        try (var input = new javax.imageio.stream.MemoryCacheImageInputStream(new java.io.ByteArrayInputStream(photo))) {
            var readers = javax.imageio.ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw new IllegalArgumentException("Expected JPEG or PNG");
            var reader = readers.next();
            try {
                reader.setInput(input);
                if (!Set.of("PNG", "JPEG").contains(reader.getFormatName().toUpperCase(Locale.ROOT))
                        || reader.getWidth(0) > 4096 || reader.getHeight(0) > 4096)
                    throw new IllegalArgumentException("Invalid photo format or dimensions");
                reader.read(0);
            } finally { reader.dispose(); }
        } catch (java.io.IOException e) { throw new IllegalArgumentException("Invalid photo", e); }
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

    /** Variant identity is immutable; create a new variant for a different size/color. */
    public ProductVariant createVariant(Session session,long productId,String sku,String size,String color) {
        var draft = new ProductVariant(0,productId,sku,size,color);
        return transactions.inTransaction(connection -> {
            long actor=authorization.require(connection,session,Permission.MANAGE_PRODUCTS);
            products.find(connection,productId).orElseThrow(() -> missing("Product"));
            var result=variants.insert(connection,draft);record(connection,actor,"Products","VARIANT_CREATED",result.sku(),"Record #"+result.id());return result;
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

    // ------------------------------------------------------------------ technical card

    /** Inserts or replaces the technical card. The main fabric must be a FABRIC material. */
    public ProductSpec saveSpec(Session session, ProductSpec spec) {
        Objects.requireNonNull(spec, "spec");
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_PRODUCTS);
            var product = products.find(c, spec.productId()).orElseThrow(() -> missing("Product"));
            if (spec.mainFabricId() != null) {
                var fabric = materialSpecs.find(c, spec.mainFabricId());
                if (fabric.isEmpty() || fabric.get().category() != MaterialCategory.FABRIC)
                    throw rule("The main fabric must be a material whose card category is Fabric");
            }
            if (spec.sizeSetId() != null) {
                var set = reference.sizeSet(c, spec.sizeSetId()).orElseThrow(() -> missing("Size set"));
                for (var row : specs.measurements(c, spec.productId()))
                    if (!set.sizes().contains(row.size()))
                        throw rule("The measurement chart uses size " + row.size() + ", which is not in size set " + set.code());
            }
            specs.save(c, spec);
            record(c, actor, "Products", "SPEC_SAVED", product.code(), spec.garmentType().name());
            return specs.find(c, spec.productId()).orElseThrow();
        });
    }

    public Optional<ProductSpec> spec(Session session, long productId) {
        id(productId);
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_MASTER_DATA);
            return specs.find(c, productId);
        });
    }

    /** All technical cards keyed by product id. */
    public Map<Long, ProductSpec> specs(Session session) {
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_MASTER_DATA);
            return specs.all(c);
        });
    }

    // ------------------------------------------------------------------ measurement chart

    private record Cell(String point, String size) { }

    /** Replaces the whole chart. Sizes must belong to the product's size set when it has one. */
    public List<MeasurementRow> saveMeasurements(Session session, long productId, List<MeasurementRow> rows) {
        id(productId);
        if (rows == null || rows.size() > 600 || rows.stream().anyMatch(Objects::isNull)) invalid("A chart holds up to 600 measurements");
        var copy = List.copyOf(rows);
        var cells = new HashSet<Cell>();
        var points = new HashSet<String>();
        for (var row : copy) {
            String point = row.point().toLowerCase(Locale.ROOT);
            points.add(point);
            if (!cells.add(new Cell(point, row.size()))) invalid("Point " + row.point() + " has size " + row.size() + " more than once");
        }
        if (points.size() > 100) invalid("A chart holds up to 100 points of measure");
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_PRODUCTS);
            var product = products.find(c, productId).orElseThrow(() -> missing("Product"));
            var set = sizeSetOf(c, productId);
            if (set != null) for (var row : copy)
                if (!set.sizes().contains(row.size())) invalid("Size " + row.size() + " is not in size set " + set.code());
            specs.replaceMeasurements(c, productId, copy);
            record(c, actor, "Products", "MEASUREMENTS_SAVED", product.code(), copy.size() + " measurements");
            return ordered(specs.measurements(c, productId), set);
        });
    }

    public List<MeasurementRow> measurements(Session session, long productId) {
        id(productId);
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_MASTER_DATA);
            products.find(c, productId).orElseThrow(() -> missing("Product"));
            return ordered(specs.measurements(c, productId), sizeSetOf(c, productId));
        });
    }

    private SizeSet sizeSetOf(Connection c, long productId) throws SQLException {
        var spec = specs.find(c, productId);
        if (spec.isEmpty() || spec.get().sizeSetId() == null) return null;
        return reference.sizeSet(c, spec.get().sizeSetId()).orElse(null);
    }

    /** Keeps point order and sorts sizes by size-set position when a set is known (stable sort). */
    private static List<MeasurementRow> ordered(List<MeasurementRow> rows, SizeSet set) {
        if (set == null) return rows;
        var pointRank = new HashMap<String, Integer>();
        for (var row : rows) pointRank.putIfAbsent(row.point().toLowerCase(Locale.ROOT), pointRank.size());
        var sorted = new ArrayList<>(rows);
        sorted.sort(Comparator.<MeasurementRow>comparingInt(r -> pointRank.get(r.point().toLowerCase(Locale.ROOT)))
                .thenComparingInt(r -> set.sizes().indexOf(r.size())));
        return List.copyOf(sorted);
    }

    private static RegulonException rule(String message) {
        return new RegulonException(ErrorCode.BUSINESS_RULE, message);
    }

    // ------------------------------------------------------------------ variant matrix

    /**
     * Creates every missing size x colour variant. Colour is stored as the palette name in upper case and the SKU is
     * PRODUCTCODE-SIZE-COLORCODE. Existing (size, colour) pairs are skipped; the whole run is atomic.
     */
    public List<ProductVariant> generateVariants(Session session, long productId, List<String> sizes, List<Long> colorIds) {
        id(productId);
        var sizeLabels = SizeSet.labels(sizes);
        if (colorIds == null || colorIds.isEmpty() || colorIds.size() > 50 || colorIds.stream().anyMatch(Objects::isNull))
            invalid("Choose 1 to 50 colours");
        var colours = List.copyOf(new LinkedHashSet<>(colorIds));
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_PRODUCTS);
            var product = products.find(c, productId).orElseThrow(() -> missing("Product"));
            var set = sizeSetOf(c, productId);
            if (set != null) for (String size : sizeLabels)
                if (!set.sizes().contains(size)) invalid("Size " + size + " is not in size set " + set.code());
            var existing = new HashSet<String>();
            for (var variant : variants.list(c, productId, Integer.MAX_VALUE, 0)) existing.add(variant.size() + "\u0000" + variant.color());
            var created = new ArrayList<ProductVariant>();
            for (long colorId : colours) {
                var colour = reference.color(c, colorId).orElseThrow(() -> missing("Colour"));
                String colourName = colour.name().toUpperCase(Locale.ROOT);
                for (String size : sizeLabels) {
                    if (!existing.add(size + "\u0000" + colourName)) continue;
                    created.add(variants.insert(c, new ProductVariant(0, productId, sku(product.code(), size, colour.code()), size, colourName)));
                }
            }
            if (!created.isEmpty()) record(c, actor, "Products", "VARIANTS_GENERATED", product.code(), created.size() + " variants");
            return List.copyOf(created);
        });
    }

    private static String sku(String productCode, String size, String colourCode) {
        String raw = (productCode + "-" + size + "-" + colourCode).toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9._-]", "-");
        return raw.length() <= 64 ? raw : raw.substring(0, 64);
    }
}
