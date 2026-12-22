package io.saasforge.notification.application.templateroute.region;

import java.util.Objects;

public enum TemplateRouteRegion {
    MAINLAND_CN("MAINLAND_CN"),
    HONG_KONG("HONG_KONG");

    private final String routeKey;

    TemplateRouteRegion(String routeKey) {
        this.routeKey = Objects.requireNonNull(routeKey, "routeKey must not be null");
    }

    public String routeKey() {
        return routeKey;
    }
}
