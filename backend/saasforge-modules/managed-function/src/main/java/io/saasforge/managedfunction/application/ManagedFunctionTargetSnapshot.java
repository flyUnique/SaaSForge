package io.saasforge.managedfunction.application;

import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionPlatform;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;

import java.net.URI;
import java.time.Duration;

public record ManagedFunctionTargetSnapshot(
        String code,
        ManagedFunctionPlatform platform,
        ManagedFunctionTransport transport,
        InvocationMode invocationMode,
        int weight,
        boolean enabled,
        String controlPlaneProfileCode,
        String region,
        String functionName,
        String qualifier,
        URI endpoint,
        ManagedFunctionSessionRouting sessionRouting,
        Duration timeout,
        String routeConfigVersion
) {

    public ManagedFunctionTargetSnapshot {
        code = requireUnpaddedText(code, "code");
        if (platform == null) {
            throw new IllegalArgumentException("managed function target platform is required");
        }
        if (transport == null) {
            throw new IllegalArgumentException("managed function target transport is required");
        }
        if (invocationMode == null) {
            throw new IllegalArgumentException("managed function target invocationMode is required");
        }
        if (weight < 0) {
            throw new IllegalArgumentException("managed function target weight must not be negative");
        }
        if (timeout == null || timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("managed function target timeout must be positive");
        }
        routeConfigVersion = requireUnpaddedText(routeConfigVersion, "routeConfigVersion");
        controlPlaneProfileCode = optionalUnpaddedText(controlPlaneProfileCode, "controlPlaneProfileCode");
        region = optionalUnpaddedText(region, "region");
        functionName = optionalUnpaddedText(functionName, "functionName");
        qualifier = optionalUnpaddedText(qualifier, "qualifier");
        validateEndpoint(endpoint, transport == ManagedFunctionTransport.DIRECT_HTTP);
        if (sessionRouting == null) {
            throw new IllegalArgumentException("managed function target sessionRouting is required");
        }
        validateProviderFields(platform, region, functionName);
    }

    private static void validateProviderFields(
            ManagedFunctionPlatform platform,
            String region,
            String functionName
    ) {
        if (platform == ManagedFunctionPlatform.GENERIC) {
            return;
        }
        requireUnpaddedText(region, "region");
        requireUnpaddedText(functionName, "functionName");
    }

    private static void validateEndpoint(URI endpoint, boolean required) {
        if (endpoint == null) {
            if (required) {
                throw new IllegalArgumentException("managed function target endpoint is required");
            }
            return;
        }
        if (!endpoint.isAbsolute()
                || endpoint.getHost() == null
                || !("http".equalsIgnoreCase(endpoint.getScheme())
                || "https".equalsIgnoreCase(endpoint.getScheme()))
                || endpoint.getUserInfo() != null
                || endpoint.getQuery() != null
                || endpoint.getFragment() != null) {
            throw new IllegalArgumentException(
                    "managed function target endpoint must be an absolute http or https URI"
                            + " without user info, query or fragment");
        }
    }

    private static String optionalUnpaddedText(String value, String field) {
        return value == null ? null : requireUnpaddedText(value, field);
    }

    private static String requireUnpaddedText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("managed function target " + field + " is required");
        }
        if (!value.equals(value.trim())) {
            throw new IllegalArgumentException(
                    "managed function target " + field + " must not have surrounding whitespace");
        }
        return value;
    }
}
