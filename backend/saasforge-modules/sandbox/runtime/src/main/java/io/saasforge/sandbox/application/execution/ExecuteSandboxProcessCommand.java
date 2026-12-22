package io.saasforge.sandbox.application.execution;

import io.saasforge.sandbox.core.scope.SandboxResourceScopes;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public record ExecuteSandboxProcessCommand(
        SandboxExecutionAuthority authority,
        String ownerType,
        String ownerRef,
        String templateCode,
        int templateVersion,
        String profileCode,
        int profileVersion,
        String providerRouteCode,
        int providerRouteVersion,
        SandboxProcessSpec process,
        List<SandboxInlineInputArtifact> inlineInputArtifacts,
        Set<String> outputPaths,
        Duration waitTimeout,
        String idempotencyKey,
        SandboxResourceScopes resourceScopes
) {

    /** Existing callers keep their APP-first resolution contract. */
    public ExecuteSandboxProcessCommand(
        SandboxExecutionAuthority authority,
        String ownerType,
        String ownerRef,
        String templateCode,
        int templateVersion,
        String profileCode,
        int profileVersion,
        String providerRouteCode,
        int providerRouteVersion,
        SandboxProcessSpec process,
        List<SandboxInlineInputArtifact> inlineInputArtifacts,
        Set<String> outputPaths,
        Duration waitTimeout,
        String idempotencyKey
    ) {
        this(authority, ownerType, ownerRef, templateCode, templateVersion, profileCode, profileVersion, providerRouteCode, providerRouteVersion, process, inlineInputArtifacts, outputPaths, waitTimeout, idempotencyKey, null);
    }

    public ExecuteSandboxProcessCommand {
        Objects.requireNonNull(authority, "authority must not be null");
        ownerType = nonBlank(ownerType, "ownerType");
        ownerRef = nonBlank(ownerRef, "ownerRef");
        templateCode = nonBlank(templateCode, "templateCode");
        positive(templateVersion, "templateVersion");
        profileCode = nonBlank(profileCode, "profileCode");
        positive(profileVersion, "profileVersion");
        providerRouteCode = nonBlank(providerRouteCode, "providerRouteCode");
        positive(providerRouteVersion, "providerRouteVersion");
        Objects.requireNonNull(process, "process must not be null");
        inlineInputArtifacts = List.copyOf(Objects.requireNonNull(inlineInputArtifacts, "inlineInputArtifacts must not be null"));
        inlineInputArtifacts.forEach(input -> Objects.requireNonNull(input, "inlineInputArtifact must not be null"));
        outputPaths = Set.copyOf(Objects.requireNonNull(outputPaths, "outputPaths must not be null"));
        outputPaths.forEach(path -> nonBlank(path, "outputPath"));
        waitTimeout = boundedDuration(waitTimeout, "waitTimeout");
        idempotencyKey = nonBlank(idempotencyKey, "idempotencyKey");
    }

    String templateRef() {
        return templateCode + "@" + templateVersion;
    }

    String profileRef() {
        return profileCode + "@" + profileVersion;
    }

    String providerRouteRef() {
        return providerRouteCode + "@" + providerRouteVersion;
    }

    private static Duration boundedDuration(Duration value, String name) {
        Objects.requireNonNull(value, name + " must not be null");
        if (value.isZero() || value.isNegative() || value.compareTo(Duration.ofDays(30)) > 0) {
            throw new IllegalArgumentException(name + " is outside the allowed range");
        }
        return value;
    }

    private static void positive(int value, String name) {
        if (value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }

    private static String nonBlank(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }
}
