package com.regulon.production.domain;

public record ProductionMaterial(long productionOrderId, long materialId, long quantityPerUnit) { }
