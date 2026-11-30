package com.regulon.quality.domain;

import static com.regulon.masterdata.domain.MasterDataValidation.invalid;

/**
 * Single sampling plans for normal inspection at general inspection level II (ISO 2859-1 / ANSI Z1.4 tables I and II-A),
 * for the AQL values in {@link AqlLevel}. Arrows in the table are followed to the plan they point at, so a plan's sample
 * size can differ from the lot's code letter.
 */
public final class Aql {
    private Aql() { }

    private static final char[] LETTERS = "ABCDEFGHJKLMNPQR".toCharArray();
    private static final int[] SAMPLES = {2, 3, 5, 8, 13, 20, 32, 50, 80, 125, 200, 315, 500, 800, 1250, 2000};
    /** Largest lot size of code letters A..P; larger lots use Q. */
    private static final long[] LOT_LIMITS = {8, 15, 25, 50, 90, 150, 280, 500, 1_200, 3_200, 10_000, 35_000, 150_000, 500_000};
    /** Acceptance numbers along a table diagonal after the first 0/1 plan and its two arrows. */
    private static final int[] ACCEPT = {1, 2, 3, 5, 7, 10, 14, 21};

    /** One AQL's plan: inspect {@code sampleSize} pieces, accept the lot with at most {@code accept} defects. */
    public record Plan(AqlLevel level, char codeLetter, int sampleSize, int accept, int reject) { }

    public static char codeLetter(long lotSize) {
        if (lotSize < 1) invalid("Lot size must be positive");
        for (int i = 0; i < LOT_LIMITS.length; i++) if (lotSize <= LOT_LIMITS[i]) return LETTERS[i];
        return 'Q';
    }

    public static Plan plan(long lotSize, AqlLevel level) {
        int letter = new String(LETTERS).indexOf(codeLetter(lotSize));
        int k = letter - level.start;
        int planLetter, accept;
        if (k <= 1) { planLetter = level.start; accept = 0; }          // 0/1, or arrows pointing at it
        else if (k == 2) { planLetter = level.start + 3; accept = 1; } // arrow down to the first 1/2 plan
        else { int i = Math.min(k - 3, ACCEPT.length - 1); planLetter = level.start + 3 + i; accept = ACCEPT[i]; }
        return new Plan(level, LETTERS[planLetter], SAMPLES[planLetter], accept, accept + 1);
    }

    /** Major and minor plans for a lot; the audit inspects the larger sample, never more than the lot. */
    public record AuditPlan(long lotSize, char codeLetter, int sampleSize, Plan major, Plan minor) {
        public boolean fullInspection() { return sampleSize >= lotSize; }

        /** Critical defects always fail; major and minor fail at their rejection numbers. */
        public Verdict verdict(long critical, long major, long minor) {
            return critical > 0 || major >= this.major.reject() || minor >= this.minor.reject() ? Verdict.FAIL : Verdict.PASS;
        }
    }

    public static AuditPlan audit(long lotSize, AqlLevel major, AqlLevel minor) {
        if (major == null || minor == null) invalid("Choose the major and minor AQL");
        var majorPlan = plan(lotSize, major); var minorPlan = plan(lotSize, minor);
        int sample = (int) Math.min(lotSize, Math.max(majorPlan.sampleSize(), minorPlan.sampleSize()));
        return new AuditPlan(lotSize, codeLetter(lotSize), sample, majorPlan, minorPlan);
    }
}
