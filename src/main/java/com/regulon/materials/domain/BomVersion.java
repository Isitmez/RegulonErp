package com.regulon.materials.domain;

import java.util.List;

/** Historical definition; no mutation API is provided. */
public record BomVersion(long id, long variantId, String version, long createdBy, String createdAt,
                         List<BomComponentInput> components) {
    public BomVersion { components = List.copyOf(components); }
}
