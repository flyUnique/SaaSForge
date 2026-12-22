package io.saasforge.app.metadatapublication.adapter.platform;

import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Action;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Capability;
import io.saasforge.metadatarelease.port.publication.MetadataPublicationProvider;
import io.saasforge.notification.application.NotificationApplicationService;
import java.util.List;
import java.util.Set;
import io.saasforge.security.SecurityContext;

public final class MessageEventRulePublicationProvider implements MetadataPublicationProvider {
    private final NotificationApplicationService service;
    public MessageEventRulePublicationProvider(NotificationApplicationService service) { this.service = service; }
    @Override public String resourceType() { return "MESSAGE_EVENT_RULE"; }
    @Override public List<Capability> actions(SecurityContext context, MetadataRevision revision) {
        PlatformPublicationSupport.identity(context, revision, resourceType(), Set.of(MetadataScope.APP, MetadataScope.TENANT));
        return List.of(PlatformPublicationSupport.capability(Action.PUBLISH, "发布", PlatformPublicationSupport.permission(context, "notification:message:manage"),
                "DRAFT".equals(revision.lifecycle()), "仅草稿可发布"));
    }
    @Override public Long execute(SecurityContext context, MetadataRevision expected, Action action, String reason) {
        PlatformPublicationSupport.requireAction(actions(context, expected), action);
        service.publishEventRule(context, Long.parseLong(expected.identity().resourceKey()), expected.identity().tenantId(), expected.id(), expected.contentRevision());
        return expected.id();
    }
}
