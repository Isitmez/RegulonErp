package com.regulon.central;

import com.fasterxml.jackson.annotation.*;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.regulon.pricing.domain.BulkPriceRule;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jdk8.Jdk8Module;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.regulon.common.domain.ErrorCode;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.stream.Collectors;

final class Protocol {
    @JsonTypeInfo(use = JsonTypeInfo.Id.DEDUCTION)
    @JsonSubTypes({@JsonSubTypes.Type(BulkPriceRule.PercentChange.class), @JsonSubTypes.Type(BulkPriceRule.TargetMargin.class)})
    private interface PriceRuleWireType {}

    static final ObjectMapper JSON = new ObjectMapper().registerModule(new Jdk8Module())
            .registerModule(new JavaTimeModule()).addMixIn(BulkPriceRule.class, PriceRuleWireType.class)
            .setVisibility(PropertyAccessor.IS_GETTER, JsonAutoDetect.Visibility.NONE)
            .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES);
    static final String PREFIX = "/api/v1/";
    static final int MAX_REQUEST = 14_000_000;
    record Failure(ErrorCode code, String message) {}
    static String route(String service, Method operation) {
        String signature = Arrays.stream(operation.getParameterTypes()).map(Class::getSimpleName)
                .collect(Collectors.joining("-")).replace("[]", "Array");
        return PREFIX + service + "/" + operation.getName() + "/" + signature;
    }
    private Protocol() {}
}
