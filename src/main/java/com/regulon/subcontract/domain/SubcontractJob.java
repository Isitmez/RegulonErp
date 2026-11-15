package com.regulon.subcontract.domain;
import java.time.LocalDate;
/** Receipt counts record subcontract handover, not quality-approved finished stock. */
public record SubcontractJob(long id,String jobNumber,long productionOrderId,long supplierId,long quantity,
        LocalDate dueDate,long agreedCostMinor,long acceptedQuantity,long rejectedQuantity,SubcontractStatus status,
        long createdBy,Long sentBy,String sentAt) {
    public long remainingQuantity(){return quantity-acceptedQuantity-rejectedQuantity;}
}
