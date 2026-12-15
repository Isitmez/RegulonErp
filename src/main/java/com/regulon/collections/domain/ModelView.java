package com.regulon.collections.domain;

/**
 * A garment model with its product card's size/colour range and demand: pieces and orders that are still open
 * (confirmed, in production or partly shipped). Product fields are null/zero when the model has no product card.
 */
public record ModelView(GarmentModel model, String productCode, String productName, int variants, int sizes, int colours,
                        long openPieces, int openOrders, long shippedPieces) { }
