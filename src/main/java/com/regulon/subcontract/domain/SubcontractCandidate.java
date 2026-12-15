package com.regulon.subcontract.domain;

import java.time.LocalDate;

/**
 * An in-progress sewing record whose pending pieces can still go to a workshop: {@code available} is the smaller of
 * its unreserved pending pieces and the production quantity not yet assigned to workshops.
 */
public record SubcontractCandidate(long sewingRecordId, String sewingNumber, long productionId, String productionNumber, String orderNumber,
                                   String customer, long productId, String productCode, String productName, String size, String colour,
                                   long pending, long available, LocalDate plannedStart, LocalDate plannedEnd) { }
