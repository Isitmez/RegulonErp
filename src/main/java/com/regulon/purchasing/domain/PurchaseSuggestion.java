package com.regulon.purchasing.domain;

import com.regulon.inventory.domain.MaterialUnit;

/**
 * A material that open production needs more of than company stock and open purchase orders cover. Quantities are
 * thousandths of the base unit; {@code suggested} is the shortage rounded up to whole units. Supplier, currency and
 * price come from the last purchase of the material (null when it was never bought).
 */
public record PurchaseSuggestion(long materialId, String code, String name, MaterialUnit unit, long needed, long available, long onOrder,
                                 long shortage, long suggested, Long supplierId, String supplier, String currency, Long lastPriceMinor) { }
