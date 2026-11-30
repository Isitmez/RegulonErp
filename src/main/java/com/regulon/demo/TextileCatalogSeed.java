package com.regulon.demo;

import com.regulon.Backend;
import com.regulon.inventory.domain.*;
import com.regulon.materials.domain.BomComponentInput;
import com.regulon.products.domain.*;
import com.regulon.security.domain.Session;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Realistic textile master data for the demonstration workspace: palette, size sets, fabrics, trims and product cards. */
final class TextileCatalogSeed {
    private static final List<String> ADULT = List.of("XS", "S", "M", "L", "XL", "XXL");
    private final Backend backend;
    private final Session admin;

    private TextileCatalogSeed(Backend backend, Session admin) { this.backend = backend; this.admin = admin; }

    /** Ids the commercial seed builds on. */
    record Catalog(long white, long black, long navy, long grey, long polo, long sweat, long rib, long pique, long fleece,
                   long neckLabel, long careLabel, long buttons, long polybag) { }

    /** Adds the catalogue around the demo T-shirt ({@code teeId}) and its single-jersey fabric ({@code fabricId}). */
    static Catalog seed(Backend backend, Session admin, long teeId, long fabricId) {
        return new TextileCatalogSeed(backend, admin).run(teeId, fabricId);
    }

    private Catalog run(long teeId, long fabricId) {
        var colours = backend.referenceData();
        long white = colours.createColor(admin, "WHT", "White", "11-0601 TCX", "#F7F7F5").id();
        long black = colours.createColor(admin, "BLK", "Black", "19-4008 TCX", "#1C1C1E").id();
        long navy = colours.createColor(admin, "NVY", "Navy", "19-4024 TCX", "#1F2A44").id();
        long grey = colours.createColor(admin, "GRM", "Heather grey", "16-3907 TCX", "#A3A6AA").id();
        colours.createColor(admin, "BLU", "Blue", "19-4052 TCX", "#2B5AA0");
        long adult = colours.createSizeSet(admin, "ADULT-TOPS", "Adult tops XS-XXL", ADULT).id();
        colours.createSizeSet(admin, "KIDS", "Kids 4-12 years", List.of("4Y", "6Y", "8Y", "10Y", "12Y"));

        fabric(fabricId, "Single jersey", 160, 1800, 50, 30, "Combed ring-spun Ne 30/1", Map.of(Fiber.COTTON, 100));
        long rib = fabric(material("RIB-1X1", "1x1 Rib 95/5", MaterialUnit.METER), "1x1 Rib", 220, 1000, 40, 20,
                "Collar and cuff rib, open width", Map.of(Fiber.COTTON, 95, Fiber.ELASTANE, 5));
        long pique = fabric(material("PIQUE-210", "Piqué 100% cotton", MaterialUnit.METER), "Piqué", 210, 1800, 50, 30,
                "Polo body fabric", Map.of(Fiber.COTTON, 100));
        long fleece = fabric(material("FLEECE-300", "3-thread fleece 80/20", MaterialUnit.METER), "3-thread fleece", 300, 1850, 60, 40,
                "Brushed back", Map.of(Fiber.COTTON, 80, Fiber.POLYESTER, 20));
        long neckLabel = trim("LBL-NECK", "Woven neck label", MaterialCategory.LABEL, Map.of(Fiber.POLYESTER, 100));
        long careLabel = trim("LBL-CARE", "Printed care label", MaterialCategory.LABEL, Map.of(Fiber.POLYESTER, 100));
        long buttons = trim("BTN-POLO", "Polo button 15L", MaterialCategory.TRIM, Map.of());
        long polybag = trim("PACK-BAG", "Recycled polybag", MaterialCategory.PACKAGING, Map.of());
        long one = 1_000;
        var basics = List.of(new BomComponentInput(neckLabel, one), new BomComponentInput(careLabel, one), new BomComponentInput(polybag, one));

        // Demo T-shirt: keeps its ordered M/L BLUE variants and gains a full colour range.
        backend.products().saveSpec(admin, new ProductSpec(teeId, GarmentType.T_SHIRT, TargetGroup.UNISEX, Fit.REGULAR, Neckline.CREW,
                Sleeve.SHORT, fabricId, adult, "SS27", "Basic crew-neck T-shirt with rib neckband",
                "Machine wash 30°C · Do not tumble dry · Iron low · Wash dark colours separately"));
        chart(teeId, List.of(Map.entry("Chest width (½)", List.of(460, 490, 520, 550, 580, 610)), Map.entry("Body length (HPS)", List.of(660, 680, 700, 720, 740, 760)),
                Map.entry("Sleeve length", List.of(190, 195, 200, 205, 210, 215)), Map.entry("Shoulder width", List.of(410, 430, 450, 470, 490, 510))), 10);
        backend.products().generateVariants(admin, teeId, List.of("S", "M", "L", "XL"), List.of(white, black, navy));
        backend.boms().generateForProduct(admin, teeId, "V2", consumption(List.of(1_150L, 1_250L, 1_350L, 1_450L, 1_550L, 1_650L)),
                with(basics, new BomComponentInput(rib, 50)));

        long polo = backend.products().create(admin, "DEMO-POLO", "Piqué polo shirt").id();
        backend.products().saveSpec(admin, new ProductSpec(polo, GarmentType.POLO, TargetGroup.MEN, Fit.REGULAR, Neckline.POLO_COLLAR,
                Sleeve.SHORT, pique, adult, "SS27", "Three-button piqué polo with flat-knit collar", "Machine wash 40°C · Iron medium"));
        chart(polo, List.of(Map.entry("Chest width (½)", List.of(480, 510, 540, 570, 600, 630)), Map.entry("Body length (HPS)", List.of(690, 710, 730, 750, 770, 790)),
                Map.entry("Placket length", List.of(150, 150, 160, 160, 170, 170))), 10);
        backend.products().generateVariants(admin, polo, ADULT, List.of(navy, white));
        backend.boms().generateForProduct(admin, polo, "V1", consumption(List.of(1_250L, 1_350L, 1_450L, 1_550L, 1_650L, 1_750L)),
                with(basics, new BomComponentInput(buttons, 3_000), new BomComponentInput(rib, 80)));

        long sweat = backend.products().create(admin, "DEMO-SWEAT", "Crew-neck sweatshirt").id();
        backend.products().saveSpec(admin, new ProductSpec(sweat, GarmentType.SWEATSHIRT, TargetGroup.UNISEX, Fit.RELAXED, Neckline.CREW,
                Sleeve.LONG, fleece, adult, "AW27", "Relaxed fleece sweatshirt with rib cuffs and hem", "Wash inside out at 30°C · Do not tumble dry"));
        chart(sweat, List.of(Map.entry("Chest width (½)", List.of(530, 560, 590, 620, 650, 680)), Map.entry("Body length (HPS)", List.of(650, 670, 690, 710, 730, 750)),
                Map.entry("Sleeve length", List.of(600, 615, 630, 645, 660, 675))), 15);
        backend.products().generateVariants(admin, sweat, List.of("S", "M", "L", "XL"), List.of(grey, black));
        backend.boms().generateForProduct(admin, sweat, "V1", consumption(List.of(1_600L, 1_700L, 1_800L, 1_900L, 2_000L, 2_100L)),
                with(basics, new BomComponentInput(rib, 250)));
        return new Catalog(white, black, navy, grey, polo, sweat, rib, pique, fleece, neckLabel, careLabel, buttons, polybag);
    }

    private long material(String code, String name, MaterialUnit unit) {
        return backend.materials().create(admin, code, name, unit).id();
    }

    private long fabric(long id, String structure, int gsm, int widthMm, int shrinkLength, int shrinkWidth, String notes, Map<Fiber, Integer> fibres) {
        backend.materials().saveSpec(admin, new MaterialSpec(id, MaterialCategory.FABRIC, FabricConstruction.KNIT, structure, gsm, widthMm,
                shrinkLength, shrinkWidth, null, notes, fibres));
        return id;
    }

    private long trim(String code, String name, MaterialCategory category, Map<Fiber, Integer> fibres) {
        long id = material(code, name, MaterialUnit.PIECE);
        backend.materials().saveSpec(admin, new MaterialSpec(id, category, null, null, null, null, null, null, null, null, fibres));
        return id;
    }

    /** Values per adult size XS..XXL in millimetres, in the given point order. */
    private void chart(long product, List<Map.Entry<String, List<Integer>>> points, int tolerance) {
        var rows = new ArrayList<MeasurementRow>();
        for (var point : points)
            for (int i = 0; i < ADULT.size(); i++) rows.add(new MeasurementRow(point.getKey(), ADULT.get(i), point.getValue().get(i), tolerance));
        backend.products().saveMeasurements(admin, product, rows);
    }

    private static Map<String, Long> consumption(List<Long> perAdultSize) {
        var result = new LinkedHashMap<String, Long>();
        for (int i = 0; i < ADULT.size(); i++) result.put(ADULT.get(i), perAdultSize.get(i));
        return result;
    }

    private static List<BomComponentInput> with(List<BomComponentInput> base, BomComponentInput... extra) {
        var result = new ArrayList<>(base);
        result.addAll(List.of(extra));
        return result;
    }
}
