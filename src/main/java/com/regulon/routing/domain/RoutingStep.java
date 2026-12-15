package com.regulon.routing.domain;

import static com.regulon.masterdata.domain.MasterDataValidation.*;

/**
 * One step of a product's sewing routing. {@code operationId} links the library operation it came from (null for a
 * free-typed step); name, machine and SAM are the product's own values.
 */
public record RoutingStep(Long operationId, String name, Machine machine, long samMilli) {
    public RoutingStep {
        if (operationId != null) id(operationId);
        name = required(name, "Operation name", 120);
        if (machine == null) invalid("Machine is required");
        sam(samMilli);
    }

    static void sam(long samMilli) {
        if (samMilli < 1 || samMilli > 600_000) invalid("Standard minutes must be between 0.001 and 600");
    }

    public static RoutingStep of(SewingOperation operation) {
        return new RoutingStep(operation.id(), operation.name(), operation.machine(), operation.samMilli());
    }
}
