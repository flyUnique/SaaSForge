package io.saasforge.sandbox.application.config;

import io.saasforge.sandbox.application.config.SandboxConfigurationService.ProviderRouteDefinition;
import io.saasforge.sandbox.port.SandboxConfigurationRepository.SandboxProviderRouteRow;
import io.saasforge.sandbox.port.SandboxProviderCredentialPort.Candidate;
import io.saasforge.security.SecurityContext;
import io.saasforge.metadata.MetadataScope;

/** Application composition for credentials owned by the exact Sandbox route revision. */
public interface SandboxRouteCredentialMaintenance {
    SandboxRouteCredentialMaintenance NONE = new SandboxRouteCredentialMaintenance() { };

    default void validate(ProviderRouteDefinition definition, SandboxProviderRouteRow existing,
            SecurityContext manager, Long credentialId) {
    }

    default void attach(SandboxProviderRouteRow route, SecurityContext manager, Long credentialId) {
    }

    default Long selectFromPublishedRoute(SecurityContext manager, MetadataScope scope, Long routeId,
            String provider, String protocol, String snapshot, boolean lock) {
        return null;
    }

    default void validateCandidate(String provider, String protocol, Candidate candidate) {
    }
}
