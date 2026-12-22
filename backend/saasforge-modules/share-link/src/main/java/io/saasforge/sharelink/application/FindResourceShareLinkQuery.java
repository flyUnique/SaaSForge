package io.saasforge.sharelink.application;

import java.util.Objects;

public record FindResourceShareLinkQuery(
        Long shareLinkId,
        String scenario,
        String resourceType,
        String resourceCode
) {

    public FindResourceShareLinkQuery {
        Objects.requireNonNull(scenario, "scenario");
        Objects.requireNonNull(resourceType, "resourceType");
        Objects.requireNonNull(resourceCode, "resourceCode");
        scenario = scenario.trim();
        resourceType = resourceType.trim();
        resourceCode = resourceCode.trim();
    }
}
