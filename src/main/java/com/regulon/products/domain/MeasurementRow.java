package com.regulon.products.domain;

import com.regulon.masterdata.domain.SizeSet;
import static com.regulon.masterdata.domain.MasterDataValidation.*;

/** One cell of a measurement chart: a point of measure for one size, in millimetres. */
public record MeasurementRow(String point, String size, int valueMm, int toleranceMm) {
    public MeasurementRow {
        point = required(point, "Point of measure", 80);
        size = SizeSet.label(size);
        if (valueMm < 1 || valueMm > 5000) invalid("Measurement must be between 0.1 and 500 cm");
        if (toleranceMm < 0 || toleranceMm > 200) invalid("Tolerance must be between 0 and 20 cm");
    }
}
