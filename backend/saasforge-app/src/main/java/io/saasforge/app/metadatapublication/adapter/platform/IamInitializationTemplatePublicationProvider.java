package io.saasforge.app.metadatapublication.adapter.platform;

import io.saasforge.app.metadatachange.adapter.NativeMetadataProviderSupport;
import io.saasforge.iam.application.IamInitializationTargetAccess;
import io.saasforge.iam.application.IamTenantAppInitializationService;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Action;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Capability;
import io.saasforge.metadatarelease.port.publication.MetadataPublicationProvider;
import io.saasforge.security.SecurityContext;
import java.util.List;
import java.util.Set;

public final class IamInitializationTemplatePublicationProvider implements MetadataPublicationProvider {
    private final IamTenantAppInitializationService service;
    public IamInitializationTemplatePublicationProvider(IamTenantAppInitializationService service) { this.service = service; }
    @Override public String resourceType() { return "IAM_INITIALIZATION_TEMPLATE"; }
    @Override public List<Capability> actions(SecurityContext context, MetadataRevision revision) {
        PlatformPublicationSupport.identity(context, revision, resourceType(), Set.of(MetadataScope.APP));
        boolean permitted;
        try { IamInitializationTargetAccess.require(context, revision.identity().appId(), "write"); permitted = true; }
        catch (io.saasforge.error.ApplicationException denied) { permitted = false; }
        return List.of(PlatformPublicationSupport.capability(Action.ACTIVATE, "设为当前版本", permitted,
                "PUBLISHED".equals(revision.lifecycle()) && !Boolean.TRUE.equals(revision.effective()), "仅未生效的已发布版本可激活"));
    }
    @Override public Long execute(SecurityContext context, MetadataRevision expected, Action action, String reason) {
        PlatformPublicationSupport.requireAction(actions(context, expected), action);
        // Version content is immutable; the owning service locks the exact App/template before changing its pointer.
        return service.activateTemplateVersion(context, NativeMetadataProviderSupport.resourceId(expected.identity()), expected.id()).versionId();
    }
}
