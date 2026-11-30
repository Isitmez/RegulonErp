package com.regulon.masterdata.domain;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import static com.regulon.masterdata.domain.MasterDataValidation.*;

/** Ordered, reusable list of size labels (e.g. XS..XXL). Labels are uppercase and unique. */
public record SizeSet(long id, String code, String name, List<String> sizes) {
    public SizeSet {
        entityId(id);
        code = MasterDataValidation.code(code);
        name = required(name, "Size set name", 200);
        sizes = labels(sizes);
    }

    /** Normalises a list of size labels: stripped, uppercase, unique, 1 to 30 entries. */
    public static List<String> labels(List<String> input) {
        if (input == null || input.isEmpty() || input.size() > 30) invalid("A size set needs 1 to 30 sizes");
        var result = new ArrayList<String>(input.size());
        var seen = new HashSet<String>();
        for (String raw : input) {
            String label = label(raw);
            if (!seen.add(label)) invalid("Size " + label + " occurs more than once");
            result.add(label);
        }
        return List.copyOf(result);
    }

    /** Normalises a single size label. */
    public static String label(String raw) {
        return required(raw, "Size", 20).toUpperCase(Locale.ROOT);
    }
}
