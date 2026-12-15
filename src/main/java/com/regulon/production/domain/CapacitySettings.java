package com.regulon.production.domain;

import static com.regulon.masterdata.domain.MasterDataValidation.invalid;

/** One sewing line: operators, working minutes per day and working days per week (5 = Mon–Fri, 6 = Mon–Sat, 7 = every day). */
public record CapacitySettings(int operators, int minutesPerDay, int workdaysPerWeek) {
    public CapacitySettings {
        if (operators < 1 || operators > 1_000) invalid("Operators must be 1 to 1000");
        if (minutesPerDay < 60 || minutesPerDay > 1_440) invalid("Working minutes per day must be 60 to 1440");
        if (workdaysPerWeek < 5 || workdaysPerWeek > 7) invalid("Working days per week must be 5, 6 or 7");
    }

    public long minutesPerDayForLine() { return (long) operators * minutesPerDay; }
}
