package io.saasforge.app.metadatapublication.adapter.intelligence;

import io.saasforge.ai.application.AiUseCaseManagementApplicationService;
import io.saasforge.ai.port.AiUseCaseRepository;
import io.saasforge.app.metadatachange.adapter.ai.AiPromptMetadataVersionProvider;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Action;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Capability;
import io.saasforge.metadatarelease.port.publication.MetadataPublicationProvider;
import io.saasforge.security.SecurityContext;
import java.util.List;
import java.util.Objects;

public final class AiPromptPublicationProvider implements MetadataPublicationProvider {
    private final AiUseCaseRepository useCases;
    private final AiPromptMetadataVersionProvider history;
    private final AiUseCaseManagementApplicationService service;

    public AiPromptPublicationProvider(AiUseCaseRepository useCases, AiPromptMetadataVersionProvider history,
            AiUseCaseManagementApplicationService service) {
        this.useCases = useCases;
        this.history = history;
        this.service = service;
    }

    @Override public String resourceType() { return "AI_PROMPT"; }

    @Override public List<Capability> actions(SecurityContext context, MetadataRevision revision) {
        return IntelligencePublicationSupport.action(context, revision, resourceType(), "ai:use-case:publish",
                revision.identity().scope() == MetadataScope.APP, Action.PUBLISH, "发布提示词", "DRAFT".equals(revision.lifecycle()));
    }

    @Override public Long execute(SecurityContext context, MetadataRevision expected, Action action, String reason) {
        IntelligencePublicationSupport.requireAction(actions(context, expected), action);
        var identity = expected.identity();
        var current = history.get(context, identity, expected.id());
        IntelligencePublicationSupport.unchanged(expected, current.contentRevision(), current.lifecycle(), current.changedAt());
        var parent = useCases.findByScope(identity.appId(), identity.tenantId(), identity.resourceKey())
                .orElseThrow(IntelligencePublicationSupport::missing);
        if (!identity.appId().equals(parent.appId()) || !Objects.equals(identity.tenantId(), parent.tenantId())
                || !identity.resourceKey().equals(parent.useCaseCode())) throw IntelligencePublicationSupport.missing();
        // The native prompt content revision includes its CAS token; never use a newly read token to publish stale content.
        String[] parts = expected.contentRevision().split(":", 3);
        if (parts.length != 3 || !parts[0].equals(expected.id().toString())) throw IntelligencePublicationSupport.missing();
        long expectedTemplateVersionNo = Long.parseLong(parts[1]);
        service.activate(context, io.saasforge.metadata.MetadataScope.valueOf(identity.scope().name()),
                identity.resourceKey(), Math.toIntExact(expected.versionNo()), parent.versionNo(), expectedTemplateVersionNo);
        return expected.id();
    }
}
