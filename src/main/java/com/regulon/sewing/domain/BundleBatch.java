package com.regulon.sewing.domain;

/**
 * A completed cutting batch of an active work order as the bundling screen lists it: pieces cut, bundles made and
 * completed, whether the style has a routing and whether its pieces were received into sewing.
 */
public record BundleBatch(long cuttingId, String cuttingNumber, String productionNumber, String orderNumber, String productCode, String productName,
                          String size, String colour, long quantity, int bundles, int completedBundles, boolean routing, long received) { }
