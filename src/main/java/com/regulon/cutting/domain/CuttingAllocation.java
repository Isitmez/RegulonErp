package com.regulon.cutting.domain;

public record CuttingAllocation(long id, long cuttingRecordId, long lotId, long reservationId, long quantity) { }
