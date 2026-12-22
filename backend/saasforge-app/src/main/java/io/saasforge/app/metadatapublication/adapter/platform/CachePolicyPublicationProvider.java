package io.saasforge.app.metadatapublication.adapter.platform;

import io.saasforge.cache.adapter.metadata.CachePolicyMetadataAccessPolicy;
import io.saasforge.cache.application.CachePolicyManagementService;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Action;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Capability;
import io.saasforge.metadatarelease.port.publication.MetadataPublicationProvider;
import io.saasforge.security.SecurityContext;
import java.util.List;
import java.util.Set;

public final class CachePolicyPublicationProvider implements MetadataPublicationProvider {
    private final CachePolicyManagementService service;
    private final CachePolicyMetadataAccessPolicy access;
    public CachePolicyPublicationProvider(CachePolicyManagementService service, CachePolicyMetadataAccessPolicy access) {
        this.service = service; this.access = access;
    }
    @Override public String resourceType() { return "CACHE_POLICY"; }
    @Override public List<Capability> actions(SecurityContext context, MetadataRevision revision) {
        PlatformPublicationSupport.identity(context, revision, resourceType(), Set.of(MetadataScope.APP, MetadataScope.GLOBAL));
        boolean permitted;
        try { access.requireWrite(context, revision.identity()); permitted = true; }
        catch (io.saasforge.error.ApplicationException denied) { permitted = false; }
        return List.of(PlatformPublicationSupport.capability(Action.PUBLISH, "发布", permitted, "DRAFT".equals(revision.lifecycle()), "请先保存新的配置草稿"));
    }
    @Override public Long execute(SecurityContext context, MetadataRevision expected, Action action, String reason) {
        PlatformPublicationSupport.requireAction(actions(context, expected), action);
        return service.publish(context, expected.identity().scope(), expected.identity().resourceKey(), expected.id(), expected.contentRevision()).metadataRevisionId();
    }
}
