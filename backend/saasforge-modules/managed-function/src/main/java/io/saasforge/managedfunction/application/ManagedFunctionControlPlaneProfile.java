package io.saasforge.managedfunction.application;

import io.saasforge.managedfunction.domain.ManagedFunctionPlatform;

import java.time.Duration;
import java.util.Set;

public record ManagedFunctionControlPlaneProfile(
        String code,
        ManagedFunctionPlatform platform,
        Set<String> allowedAccountIds,
        Set<String> allowedRegions,
        Set<String> allowedFunctionNames,
        Set<String> allowedQualifiers,
        String credentialReference,
        Duration maximumSessionTtl,
        Duration maximumIdleTimeout,
        Duration maximumPauseDuration,
        boolean nativePauseResumeEnabled,
        boolean preservesMemoryOnPause,
        boolean dynamicWorkspaceMount,
        boolean sessionIsolationEnabled
) {

    public ManagedFunctionControlPlaneProfile {
        code = required(code, "code");
        if (platform == null || platform == ManagedFunctionPlatform.GENERIC
                || platform == ManagedFunctionPlatform.HUAWEI_FUNCTIONGRAPH) {
            throw new IllegalArgumentException("control-plane profile requires a supported session platform");
        }
        allowedAccountIds = requiredSet(allowedAccountIds, "allowedAccountIds");
        allowedRegions = requiredSet(allowedRegions, "allowedRegions");
        allowedFunctionNames = requiredSet(allowedFunctionNames, "allowedFunctionNames");
        allowedQualifiers = normalizedSet(allowedQualifiers, "allowedQualifiers");
        credentialReference = required(credentialReference, "credentialReference");
        maximumSessionTtl = positive(maximumSessionTtl, "maximumSessionTtl");
        maximumIdleTimeout = positive(maximumIdleTimeout, "maximumIdleTimeout");
        maximumPauseDuration = positive(maximumPauseDuration, "maximumPauseDuration");
        if (preservesMemoryOnPause && !nativePauseResumeEnabled) {
            throw new IllegalArgumentException("memory preservation requires native pause/resume");
        }
    }

    public boolean matches(ManagedFunctionTargetSnapshot target) {
        if (target == null || platform != target.platform() || !code.equals(target.controlPlaneProfileCode())) {
            return false;
        }
        return allowedRegions.contains(target.region())
                && allowedFunctionNames.contains(target.functionName())
                && (target.qualifier() == null
                ? allowedQualifiers.isEmpty()
                : allowedQualifiers.contains(target.qualifier()));
    }

    public boolean allowsAccount(String accountId) {
        return accountId != null && allowedAccountIds.contains(accountId);
    }

    public void requireMatches(ManagedFunctionTargetSnapshot target) {
        if (!matches(target)) {
            throw new IllegalArgumentException("control-plane profile does not allow the managed function target");
        }
    }

    public void validateLease(Duration sessionTtl, Duration idleTimeout) {
        requireWithin(sessionTtl, maximumSessionTtl, "sessionTtl");
        requireWithin(idleTimeout, maximumIdleTimeout, "idleTimeout");
    }

    public void validatePause(Duration pauseDuration) {
        if (!nativePauseResumeEnabled) {
            throw new IllegalStateException("native pause/resume is disabled by the control-plane profile");
        }
        requireWithin(pauseDuration, maximumPauseDuration, "pauseDuration");
    }

    private static void requireWithin(Duration value, Duration maximum, String field) {
        if (value == null || value.isZero() || value.isNegative() || value.compareTo(maximum) > 0) {
            throw new IllegalArgumentException(field + " exceeds the control-plane profile limit");
        }
    }

    private static Duration positive(Duration value, String field) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException(field + " must be positive");
        }
        return value;
    }

    private static Set<String> requiredSet(Set<String> values, String field) {
        Set<String> normalized = normalizedSet(values, field);
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException(field + " must not be empty");
        }
        return normalized;
    }

    private static Set<String> normalizedSet(Set<String> values, String field) {
        if (values == null) {
            throw new IllegalArgumentException(field + " is required");
        }
        for (String value : values) {
            required(value, field + " entry");
        }
        return Set.copyOf(values);
    }

    private static String required(String value, String field) {
        if (value == null || value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException(field + " is required and must not be padded");
        }
        return value;
    }
}
