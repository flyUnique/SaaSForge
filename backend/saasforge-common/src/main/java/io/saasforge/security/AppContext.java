package io.saasforge.security;

import java.util.Objects;

public record AppContext(
        Long appId,
        String appCode,
        String appName,
        long appVersion
) {
    public AppContext {
        Objects.requireNonNull(appId, "appId must not be null");
        if (appCode == null || appCode.isBlank()) {
            throw new IllegalArgumentException("appCode must not be blank");
        }
        if (appName == null || appName.isBlank()) {
            throw new IllegalArgumentException("appName must not be blank");
        }
        if (appVersion < 0) {
            throw new IllegalArgumentException("appVersion must not be negative");
        }
    }

}
