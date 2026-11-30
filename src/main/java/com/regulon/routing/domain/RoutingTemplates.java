package com.regulon.routing.domain;

import com.regulon.products.domain.GarmentType;
import java.util.List;
import java.util.Map;

/** Standard knitwear routings by garment type, as library operation codes in sewing order. */
public final class RoutingTemplates {
    private RoutingTemplates() { }

    private static final List<String> FINISH = List.of("TRIM-THREADS", "INSPECT", "FINAL-PRESS", "FOLD-BAG");

    private static final Map<GarmentType, List<String>> TEMPLATES = Map.of(
            GarmentType.T_SHIRT, join(List.of("SHOULDER-JOIN", "NECK-RIB-RING", "NECK-RIB-ATTACH", "NECK-TAPE", "LABEL-NECK", "SLEEVE-ATTACH",
                    "SIDE-CLOSE", "LABEL-CARE", "SLEEVE-HEM", "BOTTOM-HEM")),
            GarmentType.POLO, join(List.of("PLACKET-PREP", "PLACKET-ATTACH", "SHOULDER-JOIN", "COLLAR-ATTACH", "NECK-TAPE", "LABEL-NECK",
                    "SLEEVE-ATTACH", "SIDE-CLOSE", "LABEL-CARE", "SIDE-VENT", "SLEEVE-HEM", "BOTTOM-HEM", "BUTTONHOLE-3", "BUTTON-SEW-3")),
            GarmentType.SWEATSHIRT, join(List.of("SHOULDER-JOIN", "NECK-RIB-RING", "NECK-RIB-ATTACH", "NECK-TAPE", "LABEL-NECK", "SLEEVE-ATTACH",
                    "SIDE-CLOSE", "LABEL-CARE", "CUFF-RING", "CUFF-ATTACH", "WAIST-RIB")),
            GarmentType.HOODIE, join(List.of("KANGAROO-POCKET", "SHOULDER-JOIN", "HOOD-ASSEMBLE", "HOOD-ATTACH", "LABEL-NECK", "SLEEVE-ATTACH",
                    "SIDE-CLOSE", "LABEL-CARE", "CUFF-RING", "CUFF-ATTACH", "WAIST-RIB", "DRAWCORD", "BARTACK")));

    private static final List<String> BASIC = join(List.of("SHOULDER-JOIN", "LABEL-NECK", "SIDE-CLOSE", "LABEL-CARE", "BOTTOM-HEM"));

    /** Library codes for the garment type; a basic routing for types without their own template. */
    public static List<String> codes(GarmentType type) { return type == null ? BASIC : TEMPLATES.getOrDefault(type, BASIC); }

    public static boolean hasTemplate(GarmentType type) { return type != null && TEMPLATES.containsKey(type); }

    private static List<String> join(List<String> sewing) {
        return java.util.stream.Stream.concat(sewing.stream(), FINISH.stream()).toList();
    }
}
