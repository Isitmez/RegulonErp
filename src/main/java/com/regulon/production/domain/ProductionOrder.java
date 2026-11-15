package com.regulon.production.domain;

import java.time.LocalDate;

public record ProductionOrder(long id, String productionNumber, long orderLineId, long bomVersionId,
                              long quantity, LocalDate plannedStart, LocalDate plannedEnd,
                              ProductionStatus status, long createdBy, String createdAt) { }
