package io.saasforge.app.metadatapublication.adapter.intelligence;

import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Action;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Capability;
import io.saasforge.metadatarelease.port.publication.MetadataPublicationProvider;
import io.saasforge.sandbox.application.config.SandboxConfigurationService;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.sandbox.port.SandboxConfigurationRepository;
import io.saasforge.security.SecurityContext;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public final class SandboxPublicationProvider implements MetadataPublicationProvider {
    private final String type;
    private final SandboxConfigurationRepository repository;
    private final SandboxConfigurationService service;

    public SandboxPublicationProvider(String type, SandboxConfigurationRepository repository, SandboxConfigurationService service) {
        if (!Set.of("SANDBOX_TEMPLATE", "SANDBOX_PROFILE", "SANDBOX_PROVIDER_ROUTE").contains(type)) {
            throw new IllegalArgumentException("Unsupported Sandbox publication type");
        }
        this.type = type;
        this.repository = repository;
        this.service = service;
    }

    @Override public String resourceType() { return type; }

    @Override public List<Capability> actions(SecurityContext context, MetadataRevision revision) {
        boolean enabled = "ENABLED".equals(revision.lifecycle());
        return IntelligencePublicationSupport.action(context, revision, resourceType(), "sandbox:config:manage", false,
                enabled ? Action.DISABLE : Action.ENABLE, enabled ? "禁用版本" : "启用版本",
                enabled || "DISABLED".equals(revision.lifecycle()));
    }

    @Override public Long execute(SecurityContext context, MetadataRevision expected, Action action, String reason) {
        IntelligencePublicationSupport.requireAction(actions(context, expected), action);
        var identity = expected.identity();
        var scope = MetadataScope.valueOf(identity.scope().name());
        var actor = new SandboxConfigurationService.SandboxConfigActor(context.actor().actorType(), context.actor().actorId());
        boolean enabled = action == Action.ENABLE;
        switch (type) {
            case "SANDBOX_TEMPLATE" -> {
                var row = repository.findTemplateHistory(scope, identity.appId(), identity.resourceKey(), expected.id())
                        .orElseThrow(IntelligencePublicationSupport::missing);
                check(expected, row.id(), row.scope(), row.appId(), row.code(), row.digest(), row.enabled(), row.updatedAt());
                service.publishTemplate(new SandboxConfigurationService.PublishTemplateCommand(context.appId(), scope,
                        row.code(), row.version(), row.templateSnapshot(), enabled, row.versionNo(), actor));
            }
            case "SANDBOX_PROFILE" -> {
                var row = repository.findProfileHistory(scope, identity.appId(), identity.resourceKey(), expected.id())
                        .orElseThrow(IntelligencePublicationSupport::missing);
                check(expected, row.id(), row.scope(), row.appId(), row.code(), row.digest(), row.enabled(), row.updatedAt());
                service.publishProfile(new SandboxConfigurationService.PublishProfileCommand(context.appId(), scope,
                        row.code(), row.version(), row.ttlSeconds(), row.networkAllowed(), row.backgroundProcessAllowed(),
                        enabled, row.versionNo(), actor));
            }
            case "SANDBOX_PROVIDER_ROUTE" -> {
                var row = repository.findProviderRouteHistory(scope, identity.appId(), identity.resourceKey(), expected.id())
                        .orElseThrow(IntelligencePublicationSupport::missing);
                check(expected, row.id(), row.scope(), row.appId(), row.code(), row.routeDigest(), row.enabled(), row.updatedAt());
                service.publishProviderRoute(new SandboxConfigurationService.PublishProviderRouteCommand(context.appId(), scope,
                        row.code(), row.version(), row.templateScope(), row.templateCode(), row.templateVersion(),
                        row.providerCode(), row.protocolVersion(), row.routeSnapshot(), enabled, row.versionNo(), actor));
            }
            default -> throw new IllegalArgumentException("Unsupported Sandbox publication type");
        }
        return expected.id();
    }

    private static void check(MetadataRevision expected, Long id, MetadataScope scope, Long appId,
            String code, String digest, boolean enabled, Instant changedAt) {
        var owner = expected.identity();
        if (!expected.id().equals(id) || !owner.scope().name().equals(scope.name())
                || !Objects.equals(owner.appId(), appId) || !owner.resourceKey().equals(code)) {
            throw IntelligencePublicationSupport.missing();
        }
        IntelligencePublicationSupport.unchanged(expected, digest, enabled ? "ENABLED" : "DISABLED", changedAt);
    }
}
