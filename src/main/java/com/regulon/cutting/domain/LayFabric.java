package com.regulon.cutting.domain;

import com.regulon.inventory.domain.MaterialUnit;

/** The main fabric a lay is spread from; weight and width (nullable) convert marker metres to kilograms. */
public record LayFabric(long materialId, String code, String name, MaterialUnit unit, Integer gsm, Integer widthMm) {
    /** Whether marker metres can be expressed in the fabric's unit. */
    public boolean convertible() { return unit == MaterialUnit.METER || (unit == MaterialUnit.KILOGRAM && gsm != null && widthMm != null); }

    /** A length in millimetres expressed in the fabric's unit (thousandths), or the length itself when not convertible. */
    public long fromMetres(long metreMilli) {
        return unit == MaterialUnit.KILOGRAM && gsm != null && widthMm != null ? LayMath.kilograms(metreMilli, widthMm, gsm) : metreMilli;
    }

    /** A quantity of the fabric in millimetres of length, or the quantity itself when not convertible. */
    public long toMetres(long quantity) {
        return unit == MaterialUnit.KILOGRAM && gsm != null && widthMm != null ? LayMath.metresOfWeight(quantity, widthMm, gsm) : quantity;
    }
}
