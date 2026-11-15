package com.regulon.returns.domain;
public record ReturnRecord(long id,String returnNumber,long shipmentItemId,long quantity,String reason,ReturnStatus status,String resolutionNotes) { }
