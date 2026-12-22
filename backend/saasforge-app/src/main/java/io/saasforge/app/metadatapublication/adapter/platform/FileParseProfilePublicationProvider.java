package io.saasforge.app.metadatapublication.adapter.platform;

import io.saasforge.fileparsing.application.profile.FileParseProfileManagementApplicationService;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Action;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Capability;
import io.saasforge.metadatarelease.port.publication.MetadataPublicationProvider;
import io.saasforge.security.SecurityContext;
import java.util.List;
import java.util.Set;

public final class FileParseProfilePublicationProvider implements MetadataPublicationProvider {
    private final FileParseProfileManagementApplicationService service;
    public FileParseProfilePublicationProvider(FileParseProfileManagementApplicationService service) { this.service = service; }
    @Override public String resourceType() { return "FILE_PARSE_PROFILE"; }
    @Override public List<Capability> actions(SecurityContext context, MetadataRevision revision) {
        PlatformPublicationSupport.identity(context, revision, resourceType(), Set.of(MetadataScope.APP));
        return List.of(PlatformPublicationSupport.capability(Action.PUBLISH, "发布", PlatformPublicationSupport.permission(context, "file-parsing:profile:publish"),
                "DRAFT".equals(revision.lifecycle()), "仅当前草稿可发布"));
    }
    @Override public Long execute(SecurityContext context, MetadataRevision expected, Action action, String reason) {
        PlatformPublicationSupport.requireAction(actions(context, expected), action);
        return service.publishExactDraft(context, expected.identity().resourceKey(), expected.id(), PlatformPublicationSupport.rowVersion(expected))
                .currentVersion().orElseThrow(PlatformPublicationSupport::changed).profileVersionId();
    }
}
