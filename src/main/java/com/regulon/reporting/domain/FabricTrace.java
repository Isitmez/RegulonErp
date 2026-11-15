package com.regulon.reporting.domain;

import java.util.List;

/** One persisted cutting allocation/consumption row; receipt lineage does not multiply quantities. */
public record FabricTrace(long cuttingRecordId,String cuttingNumber,long allocationId,long lotId,long materialId,
                          String materialCode,long warehouseId,String lotCode,String rollCode,long grossQuantity,
                          long wasteQuantity,List<String> receiptKeys) {
    public FabricTrace {receiptKeys=List.copyOf(receiptKeys);}
    public long usefulQuantity(){return grossQuantity-wasteQuantity;}
}
