package io.saasforge.app.metadatachange.adapter.notification;

import io.saasforge.app.metadatachange.adapter.NativeMetadataProviderSupport;

import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.notification.domain.MessageTemplate;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadatachange.core.MetadataRevisionPage;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.metadatachange.core.NativeMetadataVersionSupport;
import io.saasforge.metadatachange.port.MetadataVersionProvider;
import io.saasforge.security.SecurityContext;
import java.util.LinkedHashMap;
import java.util.Objects;
import java.util.Set;
import static io.saasforge.app.metadatachange.adapter.NativeMetadataProviderSupport.notFound;

public final class MessageTemplateMetadataVersionProvider implements MetadataVersionProvider {
    private final NotificationRepository templates;
    private final NativeMetadataVersionSupport support;
    private final MetadataSnapshotCodec codec;
    public MessageTemplateMetadataVersionProvider(NotificationRepository templates, MetadataSnapshotCodec codec) {
        this.templates = templates;
        this.codec = codec.withMaximumBytes(maximumSnapshotBytes());
        support = new NativeMetadataVersionSupport(resourceType(), Set.of(MetadataScope.APP, MetadataScope.TENANT), this.codec);
    }

    @Override public io.saasforge.metadatachange.core.MetadataRuntimeSupport runtimeSupport() {
        return new io.saasforge.metadatachange.core.MetadataRuntimeSupport(
                io.saasforge.metadatachange.core.MetadataRuntimeSupport.Selector.NATIVE_ALIAS, java.util.Set.of(MetadataScope.APP, MetadataScope.TENANT), "MESSAGE_TEMPLATE_PUBLISHED_VERSION", false, false, "TEMPLATE_PUBLICATION_IS_NATIVE_AUTHORITY", null);
    }
    @Override public String resourceType() { return "MESSAGE_TEMPLATE"; }
    @Override public int maximumSnapshotBytes() { return MetadataSnapshotCodec.MAXIMUM_PROJECTION_BYTES; }
    @Override public void requireRead(SecurityContext context, MetadataIdentity identity) {
        support.requireReadContext(context, identity);
        NativeMetadataProviderSupport.requirePermission(context, "notification:message:read");
    }
    @Override public MetadataRevision get(SecurityContext context, MetadataIdentity identity, Long revisionId) {
        requireRead(context, identity);
        NativeMetadataVersionSupport.requireRevisionId(revisionId);
        requireParent(identity);
        var version = templates.findExactTemplate(identity.appId(), identity.tenantId(), identity.resourceKey(), revisionId).orElseThrow(NativeMetadataProviderSupport::notFound);
        var result = revision(identity, version);
        if (!revisionId.equals(result.id())) throw notFound();
        return result;
    }
    @Override public MetadataRevisionPage list(SecurityContext context, MetadataIdentity identity, int pageNo, int pageSize) {
        requireRead(context, identity);
        int offset = NativeMetadataVersionSupport.requirePage(pageNo, pageSize);
        requireParent(identity);
        var rows = templates.pageExactTemplates(identity.appId(), identity.tenantId(), identity.resourceKey(), offset, pageSize);
        return new MetadataRevisionPage(rows.stream().map(row -> revision(identity, row)).toList(), templates.countExactTemplates(identity.appId(), identity.tenantId(), identity.resourceKey()));
    }
    private void requireParent(MetadataIdentity identity) {
        var parent = templates.findExactLatestTemplate(identity.appId(), identity.tenantId(), identity.resourceKey()).orElseThrow(NativeMetadataProviderSupport::notFound);
        if (!identity.appId().equals(parent.appId()) || !Objects.equals(identity.tenantId(), parent.tenantId()) || !identity.resourceKey().equals(parent.templateCode())) throw notFound();
    }
    private MetadataRevision revision(MetadataIdentity identity, MessageTemplate row) {
        var version = row;
        if (!identity.appId().equals(version.appId()) || !Objects.equals(identity.tenantId(), version.tenantId())
                || !identity.resourceKey().equals(version.templateCode())) throw notFound();
        var fields = new LinkedHashMap<String, Object>();
        fields.put("templateName", version.templateName());
        fields.put("channels", version.channels());
        fields.put("messageType", version.messageType());
        fields.put("contentFormat", version.contentFormat());
        fields.put("languageTag", version.languageTag());
        fields.put("subjectTemplate", version.subjectTemplate());
        fields.put("bodyTemplate", version.bodyTemplate());
        fields.put("providerTemplateId", version.providerTemplateId());
        fields.put("variablesSchema", codec.jsonValue(version.variablesSchema()));
        fields.put("configPayload", codec.jsonValue(version.configPayload()));
        // Runtime selection is channel-specific; this history identity has no single execution pointer.
        return support.revision(identity, version.id(), version.version(), version.updatedBy(), version.updatedAt(), version.status().name(),
                null,
                version.id() + ":" + version.versionNo() + ":" + support.snapshot(1, fields).digest(), 1, fields);
    }
}
