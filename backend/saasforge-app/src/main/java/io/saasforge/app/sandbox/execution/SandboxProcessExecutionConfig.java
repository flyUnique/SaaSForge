package io.saasforge.app.sandbox.execution;

import io.saasforge.sandbox.core.scope.SandboxResourceScopes;

import io.saasforge.sandbox.application.execution.SandboxProcessSpec;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessLimits;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public record SandboxProcessExecutionConfig(
        String templateCode,
        int templateVersion,
        String profileCode,
        int profileVersion,
        String providerRouteCode,
        int providerRouteVersion,
        String executable,
        List<String> args,
        String cwd,
        Map<String, String> environmentLiterals,
        SandboxProcessLimits limits,
        String requestPath,
        String requestContentType,
        String requestClassification,
        List<String> outputPaths,
        Duration waitTimeout,
        SandboxResourceScopes resourceScopes
) {

    /** Existing callers keep their APP-first resolution contract. */
    public SandboxProcessExecutionConfig(
        String templateCode,
        int templateVersion,
        String profileCode,
        int profileVersion,
        String providerRouteCode,
        int providerRouteVersion,
        String executable,
        List<String> args,
        String cwd,
        Map<String, String> environmentLiterals,
        SandboxProcessLimits limits,
        String requestPath,
        String requestContentType,
        String requestClassification,
        List<String> outputPaths,
        Duration waitTimeout
    ) {
        this(templateCode, templateVersion, profileCode, profileVersion, providerRouteCode, providerRouteVersion, executable, args, cwd, environmentLiterals, limits, requestPath, requestContentType, requestClassification, outputPaths, waitTimeout, null);
    }

    public SandboxProcessExecutionConfig {
        templateCode = requireText(templateCode, "templateCode");
        positive(templateVersion, "templateVersion");
        profileCode = requireText(profileCode, "profileCode");
        positive(profileVersion, "profileVersion");
        providerRouteCode = requireText(providerRouteCode, "providerRouteCode");
        positive(providerRouteVersion, "providerRouteVersion");
        executable = requireText(executable, "executable");
        args = List.copyOf(Objects.requireNonNull(args, "args must not be null"));
        args.forEach(argument -> requireText(argument, "argument"));
        cwd = workspacePath(cwd);
        environmentLiterals = Map.copyOf(Objects.requireNonNull(
                environmentLiterals,
                "environmentLiterals must not be null"
        ));
        environmentLiterals.forEach((key, value) -> {
            requireText(key, "environment literal key");
            requireText(value, "environment literal value");
        });
        Objects.requireNonNull(limits, "limits must not be null");
        requestPath = workspacePath(requestPath);
        requestContentType = requireText(requestContentType, "requestContentType");
        requestClassification = requireText(requestClassification, "requestClassification");
        outputPaths = List.copyOf(Objects.requireNonNull(outputPaths, "outputPaths must not be null"));
        outputPaths.forEach(path -> workspacePath(path));
        waitTimeout = Objects.requireNonNull(waitTimeout, "waitTimeout must not be null");
        if (waitTimeout.isZero() || waitTimeout.isNegative() || waitTimeout.compareTo(Duration.ofDays(30)) > 0) {
            throw new IllegalArgumentException("waitTimeout is outside the allowed range");
        }
    }

    public SandboxProcessSpec processSpec() {
        return new SandboxProcessSpec(
                executable,
                args,
                new SandboxWorkspacePath(cwd),
                environmentLiterals,
                limits
        );
    }

    public SandboxWorkspacePath requestWorkspacePath() {
        return new SandboxWorkspacePath(requestPath);
    }

    public Set<String> outputPathSet() {
        return Set.copyOf(outputPaths);
    }

    private static void positive(int value, String name) {
        if (value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }

    private static String workspacePath(String value) {
        return new SandboxWorkspacePath(requireText(value, "workspace path")).value();
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must be text");
        }
        return value.strip();
    }
}
