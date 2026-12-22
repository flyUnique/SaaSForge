package io.saasforge.sandbox.port;

import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.sandbox.provider.SandboxProviderRequestContext;
import io.saasforge.security.SecurityContext;

import java.net.URI;
import java.time.Instant;
import java.util.Objects;

import java.util.function.Function;

public interface SandboxProviderCredentialPort {

    void validateReference(
            MetadataScope routeScope,
            Long sourceAppId,
            String providerCode,
            SandboxProviderCredentialReference reference,
            String purpose
    );

    <T> T use(
            SandboxRuntimeScope runtimeScope,
            String providerCode,
            SandboxProviderCredentialReference reference,
            String purpose,
            Function<byte[], T> action
    );

    /** A Provider supplies the same canonical control target in validation and at each SDK call. */
    record Target(URI endpoint, String selector) {
        public Target {
            Objects.requireNonNull(endpoint);
            Objects.requireNonNull(selector);
        }
    }

    record WireRequest(String method, URI uri) {
        public WireRequest {
            Objects.requireNonNull(method);
            Objects.requireNonNull(uri);
        }
    }

    record Candidate(SecurityContext manager, MetadataScope routeScope, String templateDigest,
            String snapshot, String protocol, Long credentialId, Long routeId, Instant deadline) {
        public Candidate {
            Objects.requireNonNull(manager);
            Objects.requireNonNull(routeScope);
            Objects.requireNonNull(templateDigest);
            Objects.requireNonNull(snapshot);
            Objects.requireNonNull(protocol);
            Objects.requireNonNull(deadline);
        }
    }

    default <T> T useControl(SandboxProviderRequestContext request, String providerCode,
            SandboxProviderCredentialReference reference, String purpose, Target target,
            WireRequest wire, Instant deadline, Function<byte[], T> action) {
        return use(request.scope(), providerCode, reference, purpose, action);
    }

    default void authorizeAnonymousControl(SandboxProviderRequestContext request, String providerCode, Target target, WireRequest wire) {
    }

    default void authorizeAnonymousProbe(Candidate candidate, String providerCode, Target target, WireRequest wire) {
    }

    default <T> T probeControl(Candidate candidate, String providerCode,
            SandboxProviderCredentialReference reference, String purpose, Target target, WireRequest wire,
            Function<byte[], T> action) {
        var manager = candidate.manager();
        return use(new SandboxRuntimeScope(manager.tenantId(), manager.appId()), providerCode, reference, purpose, action);
    }

}
