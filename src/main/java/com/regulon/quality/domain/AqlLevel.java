package com.regulon.quality.domain;

import static com.regulon.masterdata.domain.MasterDataValidation.invalid;

/** Acceptance quality limits supported by the sampling table; {@code start} is the code letter of its first 0/1 plan. */
public enum AqlLevel {
    AQL_0_65("0.65", 5), AQL_1_0("1.0", 4), AQL_1_5("1.5", 3), AQL_2_5("2.5", 2), AQL_4_0("4.0", 1), AQL_6_5("6.5", 0);

    private final String label;
    final int start;
    AqlLevel(String label, int start) { this.label = label; this.start = start; }

    public String label() { return label; }

    public static AqlLevel of(String label) {
        for (var level : values()) if (level.label.equals(label)) return level;
        invalid("Unsupported AQL " + label);
        return null;
    }
}
