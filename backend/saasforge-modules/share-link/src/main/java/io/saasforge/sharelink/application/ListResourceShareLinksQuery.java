package io.saasforge.sharelink.application;

import java.util.Objects;

public record ListResourceShareLinksQuery(
        String scenario,
        String resourceType,
        String resourceCode,
        int limit,
        long offset
) {

    public ListResourceShareLinksQuery {
        Objects.requireNonNull(scenario, "scenario");
        Objects.requireNonNull(resourceType, "resourceType");
        Objects.requireNonNull(resourceCode, "resourceCode");
        scenario = scenario.trim();
        resourceType = resourceType.trim();
        resourceCode = resourceCode.trim();
    }
}
