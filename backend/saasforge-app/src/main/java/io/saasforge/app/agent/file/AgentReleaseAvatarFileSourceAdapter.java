package io.saasforge.app.agent.file;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.agent.application.definition.AgentReleaseInstallationService;
import io.saasforge.agent.core.definition.AgentAvatarMediaTypes;
import io.saasforge.app.metadatarelease.adapter.AgentReleaseAvatarSourcePort;
import io.saasforge.app.metadatarelease.adapter.file.ReleaseFileSourceProvider;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.model.PortableAttachment;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import java.util.Objects;

/** Reauthorizes the exact frozen release and its fixed native avatar binding before any content transfer. */
public final class AgentReleaseAvatarFileSourceAdapter implements AgentReleaseAvatarSourcePort {
    private final AgentReleaseInstallationService releases;
    private final FileApplicationService files;
    public AgentReleaseAvatarFileSourceAdapter(AgentReleaseInstallationService releases, FileApplicationService files) {
        this.releases = Objects.requireNonNull(releases); this.files = Objects.requireNonNull(files);
    }
    @Override public ReleaseFileSourceProvider.SourceFile describe(ReleaseAccess original, AgentReleaseInstallationService.Source source) {
        var scope = source.release().scope();
        var owner = new NativeMetadataOwner((scope.scope() == io.saasforge.metadata.MetadataScope.TENANT) ? MetadataScope.TENANT : MetadataScope.APP, scope.appId(), scope.tenantId());
        var current = releases.export(original.securityContext(), owner, source.root().code(), source.release().id());
        if (!current.equals(source)) throw changed();
        var avatarId = current.release().content().conversationExperience().avatarFileId();
        if (avatarId == null) throw changed();
        var binding = new ExpectedFileBinding(AgentAvatarFileReferences.BIZ_TYPE, current.release().definitionId().toString(), AgentAvatarFileReferences.BIZ_ROLE);
        var selected = files.describeOwnedContentSource(original.securityContext(), avatarId, binding);
        var metadata = selected.metadata();
        if (!metadata.fileId().equals(avatarId) || !selected.command().context().equals(original.securityContext())
                || !selected.command().expectedBinding().equals(binding)
                || metadata.checksumSha256() == null || !metadata.checksumSha256().matches("[0-9a-f]{64}")) throw changed();
        AgentAvatarMediaTypes.requireSupported(metadata.contentType(), metadata.sizeBytes());
        var descriptor = new PortableAttachment("agent.release.avatar", "AGENT_AVATAR", metadata.filename(), metadata.contentType(), metadata.sizeBytes(), metadata.checksumSha256());
        return new ReleaseFileSourceProvider.SourceFile(selected.command().ownerTenantId(), metadata.fileCode(), binding, descriptor, AgentAvatarMediaTypes.MAXIMUM_BYTES);
    }
    private static IllegalArgumentException changed() { return new IllegalArgumentException("AGENT_RELEASE_AVATAR_SOURCE_CHANGED"); }
}
