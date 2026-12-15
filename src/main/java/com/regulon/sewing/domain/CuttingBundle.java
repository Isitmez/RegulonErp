package com.regulon.sewing.domain;

/**
 * A bundle of cut pieces travelling together through sewing, with what its label shows and its progress:
 * {@code sequence} of {@code bundles} in the batch, {@code operations} in the style's routing, {@code done} scans,
 * pieces {@code rejected} so far, and whether its output was posted to sewing. {@code shade} null = unknown or mixed.
 */
public record CuttingBundle(long id, String bundleCode, long cuttingId, String cuttingNumber, int sequence, int bundles, long quantity,
                            String shade, String orderNumber, String productionNumber, long productId, String productCode, String productName,
                            String size, String colour, int operations, int done, long rejected, boolean completed) {
    /** Good pieces so far: quantity minus rejects. */
    public long good() { return quantity - rejected; }
}
