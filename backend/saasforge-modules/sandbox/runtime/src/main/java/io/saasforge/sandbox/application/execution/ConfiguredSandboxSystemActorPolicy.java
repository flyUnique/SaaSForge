package io.saasforge.sandbox.application.execution;

import io.saasforge.sandbox.application.SandboxActorRef;
import io.saasforge.sandbox.config.SandboxRuntimeProperties;

import java.time.Duration;
import java.util.Map;
import java.util.Objects;

public final class ConfiguredSandboxSystemActorPolicy implements SandboxSystemActorPolicy {

    private final SandboxRuntimeProperties properties;

    public ConfiguredSandboxSystemActorPolicy(SandboxRuntimeProperties properties) {
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
    }

    @Override
    public SandboxSystemActorBinding requireBinding(ExecuteSandboxProcessCommand command) {
        ExecuteSandboxProcessCommand requiredCommand = Objects.requireNonNull(command, "command must not be null");
        if (!(requiredCommand.authority() instanceof SandboxExecutionAuthority.System system)) {
            throw new IllegalArgumentException("system actor policy requires system authority");
        }
        SandboxRuntimeProperties.Execution.SystemActor configured = validatedActor(new PreflightRequest(system.scope(),
                system.actorType(), command.templateCode(), command.templateVersion(), command.profileCode(), command.profileVersion(),
                command.providerRouteCode(), command.providerRouteVersion(), command.waitTimeout(), command.resourceScopes()));
        // The configured key chooses an execution policy; it is not a requester principal type.
        return new SandboxSystemActorBinding(new SandboxActorRef("SYSTEM", system.actorId(), system.executionReference()),
                configured.getProviderRouteCode(), configured.getProviderRouteVersion(), configured.getMaximumInlineOutputBytes());
    }

    @Override
    public void validateBinding(PreflightRequest request) {
        validatedActor(Objects.requireNonNull(request, "request must not be null"));
    }

    private SandboxRuntimeProperties.Execution.SystemActor validatedActor(PreflightRequest request) {
        Map<String, SandboxRuntimeProperties.Execution.SystemActor> actors = properties.getExecution().getSystemActors();
        SandboxRuntimeProperties.Execution.SystemActor configured = actors.get(request.actorType());
        if (configured == null || !configured.isEnabled()) {
            throw new IllegalArgumentException("sandbox system actor is not configured: " + request.actorType());
        }
        requireSelector(request.templateCode(), request.templateVersion(), configured.getTemplateCode(), configured.getTemplateVersion(), "template");
        requireSelector(request.profileCode(), request.profileVersion(), configured.getProfileCode(), configured.getProfileVersion(), "profile");
        requireSelector(request.providerRouteCode(), request.providerRouteVersion(), configured.getProviderRouteCode(), configured.getProviderRouteVersion(), "providerRoute");
        Duration maximumWait = requiredDuration(configured.getMaximumWait(), "maximumWait");
        if (request.waitTimeout().compareTo(maximumWait) > 0) {
            throw new IllegalArgumentException("sandbox wait timeout exceeds system actor policy");
        }
        if (configured.getMaximumInlineOutputBytes() <= 0) {
            throw new IllegalArgumentException("maximumInlineOutputBytes must be positive");
        }
        return configured;
    }

    private static void requireSelector(
            String requestedCode,
            int requestedVersion,
            String configuredCode,
            int configuredVersion,
            String name
    ) {
        if (configuredCode == null || configuredCode.isBlank()) {
            throw new IllegalArgumentException(name + " code must not be blank");
        }
        if (configuredVersion <= 0) {
            throw new IllegalArgumentException(name + " version must be positive");
        }
        if (!configuredCode.equals(requestedCode) || configuredVersion != requestedVersion) {
            throw new IllegalArgumentException("sandbox system actor " + name + " binding mismatch");
        }
    }

    private static Duration requiredDuration(Duration value, String name) {
        Objects.requireNonNull(value, name + " must not be null");
        if (value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }
}
