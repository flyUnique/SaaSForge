package io.saasforge.managedfunction.application;

import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionPlatform;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import io.saasforge.managedfunction.port.ManagedFunctionEndpointValidator;

import java.net.URI;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public final class ManagedFunctionRouteValidator {

    private final ManagedFunctionEndpointValidator endpointValidator;

    public ManagedFunctionRouteValidator(ManagedFunctionEndpointValidator endpointValidator) {
        this.endpointValidator = Objects.requireNonNull(endpointValidator, "endpointValidator must not be null");
    }

    public void validate(String routeConfigVersion, List<TargetDraft> targets) {
        String validatedRouteConfigVersion = requireUnpaddedText(routeConfigVersion, "routeConfigVersion");
        if (targets == null || targets.isEmpty()) {
            throw new IllegalArgumentException("managed function route targets must not be empty");
        }
        Set<String> codes = new HashSet<>();
        boolean hasRoutableTarget = false;
        for (TargetDraft target : targets) {
            if (target == null) {
                throw new IllegalArgumentException("managed function route target is required");
            }
            ManagedFunctionTargetSnapshot snapshot = target.toSnapshot(validatedRouteConfigVersion);
            if (!codes.add(snapshot.code())) {
                throw new IllegalArgumentException("managed function duplicate target code " + snapshot.code());
            }
            if (snapshot.transport() == ManagedFunctionTransport.DIRECT_HTTP) {
                endpointValidator.validate(snapshot.endpoint());
            }
            hasRoutableTarget |= snapshot.enabled() && snapshot.weight() > 0;
        }
        if (!hasRoutableTarget) {
            throw new IllegalArgumentException(
                    "managed function route requires an enabled positive-weight target");
        }
    }

    private static String requireUnpaddedText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("managed function route " + field + " is required");
        }
        if (!value.equals(value.trim())) {
            throw new IllegalArgumentException(
                    "managed function route " + field + " must not have surrounding whitespace");
        }
        return value;
    }

    public record TargetDraft(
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
            Duration timeout
    ) {

        public ManagedFunctionTargetSnapshot toSnapshot(String routeConfigVersion) {
            return new ManagedFunctionTargetSnapshot(
                    code,
                    platform,
                    transport,
                    invocationMode,
                    weight,
                    enabled,
                    controlPlaneProfileCode,
                    region,
                    functionName,
                    qualifier,
                    endpoint,
                    sessionRouting,
                    timeout,
                    routeConfigVersion
            );
        }
    }
}
