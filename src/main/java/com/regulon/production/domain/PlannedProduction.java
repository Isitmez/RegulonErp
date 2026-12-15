package com.regulon.production.domain;

import java.time.LocalDate;

/** One production order a plan would create (preview) or created (result). {@code samMilli} null = no sewing operations. */
public record PlannedProduction(long orderLineId, long variantId, String sku, long bomVersionId, String bomVersion, long quantity,
                                LocalDate start, LocalDate end, int workingDays, Long samMilli, String productionNumber, Long productionId) { }
