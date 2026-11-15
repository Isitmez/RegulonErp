package com.regulon.cutting.domain;

import com.regulon.inventory.domain.StockQuantities;
import static com.regulon.masterdata.domain.MasterDataValidation.*;

/** Gross consumption includes waste; zero gross identifies a completely unused allocation. */
public record CuttingConsumptionInput(long allocationId, long grossQty, long wasteQty) {
    public CuttingConsumptionInput {
        id(allocationId);
        if (grossQty < 0 || grossQty > StockQuantities.MAXIMUM || wasteQty < 0 || wasteQty > grossQty) {
            invalid("Cutting quantities require 0 <= waste <= gross <= supported maximum");
        }
    }
    public long usefulQuantity() { return grossQty - wasteQty; }
}
