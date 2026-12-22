package io.saasforge.notification.adapter.metadata;

import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadatachange.port.MetadataRevisionLifecycleProvider;
import io.saasforge.metadatarelease.port.publication.MetadataPublicationHeadRepository;
import io.saasforge.notification.domain.MessageEventRuleStatus;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.security.SecurityContext;
import java.util.List;
import java.util.Objects;

public final class MessageEventRuleLifecycleProvider implements MetadataRevisionLifecycleProvider {
    private final MetadataPublicationHeadRepository heads;
    private final NotificationRepository runtime;
    private final MessageEventRuleMetadataAccessPolicy access;
    public MessageEventRuleLifecycleProvider(MetadataPublicationHeadRepository heads, NotificationRepository runtime, MessageEventRuleMetadataAccessPolicy access) {
        this.heads = heads; this.runtime = runtime; this.access = access;
    }
    @Override public String resourceType() { return "MESSAGE_EVENT_RULE"; }
    @Override public List<MetadataRevision> decorate(SecurityContext context, MetadataIdentity identity, List<MetadataRevision> revisions) {
        access.requireRead(context, identity);
        var head = heads.find(identity).orElse(null);
        var current = runtime.findExactEventRule(identity.appId(), identity.tenantId(), Long.parseLong(identity.resourceKey())).orElse(null);
        return revisions.stream().map(row -> {
            boolean draft = head != null && Objects.equals(head.draftRevisionId(), row.id());
            boolean published = head != null && Objects.equals(head.publishedRevisionId(), row.id());
            return new MetadataRevision(row.id(), row.identity(), row.versionNo(), row.predecessorId(), row.operation(), row.snapshot(), row.restoredFromRevisionId(),
                    row.changedBy(), row.entryAppId(), row.entryTenantId(), row.changedAt(), draft ? "DRAFT" : published ? "PUBLISHED" : "HISTORICAL",
                    published && current != null && current.status() == MessageEventRuleStatus.ENABLED, row.contentRevision(), row.restoreUnavailableReason());
        }).toList();
    }
}
