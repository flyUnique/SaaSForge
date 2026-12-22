package io.saasforge.sandbox.application.execution;

import io.saasforge.sandbox.application.SandboxActorRef;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.core.scope.SandboxResourceScopes;

import java.time.Duration;
import java.util.Objects;

public interface SandboxSystemActorPolicy {

    SandboxSystemActorBinding requireBinding(ExecuteSandboxProcessCommand command);

    /** Read-only authoring preflight; it neither grants authority nor invents an execution identity. */
    default void validateBinding(PreflightRequest request) {
        throw new UnsupportedOperationException("Sandbox system actor policy does not support authoring preflight");
    }

    record PreflightRequest(SandboxRuntimeScope scope, String actorType, String templateCode, int templateVersion,
                            String profileCode, int profileVersion, String providerRouteCode, int providerRouteVersion,
                            Duration waitTimeout, SandboxResourceScopes resourceScopes) {
        public PreflightRequest {
            Objects.requireNonNull(scope, "scope must not be null");
            if (actorType == null || actorType.isBlank()) { throw new IllegalArgumentException("actorType must not be blank"); }
            Objects.requireNonNull(waitTimeout, "waitTimeout must not be null");
            if (waitTimeout.isNegative() || waitTimeout.isZero() || waitTimeout.compareTo(Duration.ofDays(30)) > 0) {
                throw new IllegalArgumentException("waitTimeout is outside the allowed range");
            }
        }
    }

    record SandboxSystemActorBinding(
            SandboxActorRef actor,
            String providerRouteCode,
            int providerRouteVersion,
            long maximumInlineOutputBytes
    ) {

        public SandboxSystemActorBinding {
            if (providerRouteCode == null || providerRouteCode.isBlank()) {
                throw new IllegalArgumentException("providerRouteCode must not be blank");
            }
            if (providerRouteVersion <= 0) {
                throw new IllegalArgumentException("providerRouteVersion must be positive");
            }
            if (maximumInlineOutputBytes <= 0) {
                throw new IllegalArgumentException("maximumInlineOutputBytes must be positive");
            }
        }
    }
}
