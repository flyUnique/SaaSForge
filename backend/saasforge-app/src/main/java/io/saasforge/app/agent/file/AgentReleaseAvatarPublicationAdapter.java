package io.saasforge.app.agent.file;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.agent.application.definition.AgentReleaseInstallationService;
import io.saasforge.agent.core.definition.AgentAvatarMediaTypes;
import io.saasforge.agent.core.definition.AgentReleaseSnapshot;
import io.saasforge.agent.core.definition.AgentReleaseStatus;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.metadata.AgentDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentPublicationDisposition;
import io.saasforge.agent.port.metadata.AgentPublicationSelectionPort;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.metadata.AgentReleasePublicationFilePort;
import io.saasforge.app.metadatarelease.adapter.AgentReleasePortableContent;
import io.saasforge.app.metadatarelease.adapter.file.ReleaseAttachmentFileMutationGuard;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.file.application.BindOwnedMetadataFileCommand;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileAccessAction;
import io.saasforge.file.application.FileAccessDeniedException;
import io.saasforge.file.application.FileAccessMetadata;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.ReadOwnedFileContentCommand;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.AttachmentTransfer;
import io.saasforge.metadatarelease.core.model.InstallationMaterial;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import io.saasforge.metadatarelease.port.ReleaseAttachmentRepository;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import java.io.IOException;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Exact imported material or restoration source; native facts authorize the final File-module binding. */
public final class AgentReleaseAvatarPublicationAdapter implements AgentReleasePublicationFilePort {
    private record Source(Long tenantId, FileAccessMetadata metadata, ExpectedFileBinding binding) { }
    private final AgentDefinitionRepository definitions;
    private final AgentReleaseRepository releases;
    private final AgentPublicationSelectionPort selections;
    private final InstallationMaterialRepository materials;
    private final ReleaseAttachmentRepository transfers;
    private final FileApplicationService files;
    private final MetadataOwnerAuthorizationPort authority;
    private final NativeInstallationJournal journal;
    private final Supplier<AgentReleaseInstallationService> nativeService;
    private final PortableArtifactJson json = new PortableArtifactJson();

    public AgentReleaseAvatarPublicationAdapter(AgentDefinitionRepository definitions, AgentReleaseRepository releases,
            AgentPublicationSelectionPort selections, InstallationMaterialRepository materials,
            ReleaseAttachmentRepository transfers, FileApplicationService files, MetadataOwnerAuthorizationPort authority,
            NativeInstallationJournal journal, Supplier<AgentReleaseInstallationService> nativeService) {
        this.definitions = Objects.requireNonNull(definitions); this.materials = Objects.requireNonNull(materials);
        this.releases = Objects.requireNonNull(releases); this.selections = Objects.requireNonNull(selections);
        this.transfers = Objects.requireNonNull(transfers); this.files = Objects.requireNonNull(files);
        this.authority = Objects.requireNonNull(authority); this.journal = Objects.requireNonNull(journal);
        this.nativeService = Objects.requireNonNull(nativeService);
    }
    @Override public String inspect(SecurityContext original, Request request) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw denied();
        requireOwner(original, request);
        if (request.content().conversationExperience().avatarFileId() == null) return noAvatar(request);
        var source = source(original, request);
        try (var input = files.openOwnedContentForAccessBounded(command(original, source), AgentAvatarMediaTypes.MAXIMUM_BYTES)) {
            var bytes = input.readAllBytes();
            if (bytes.length != source.metadata().sizeBytes() || !Sha256Digests.bytes(bytes).equals(source.metadata().checksumSha256())) throw denied();
        } catch (IOException failure) { throw new IllegalStateException("AGENT_RELEASE_AVATAR_READ_FAILED", failure); }
        if (!source.equals(source(original, request))) throw denied();
        return digest(request, source);
    }
    @Override public String lock(SecurityContext original, Request request) {
        requireOwner(original, request);
        return request.content().conversationExperience().avatarFileId() == null ? noAvatar(request) : digest(request, source(original, request));
    }
    @Override public void bindPublished(SecurityContext original, Request request, AgentReleaseSnapshot release) {
        writeTransaction(); requireOwner(original, request);
        if (request.content().conversationExperience().avatarFileId() == null) return;
        requirePublication(original, request, release);
        var source = source(original, request); var metadata = source.metadata();
        files.bindOwnedMetadataFile(new BindOwnedMetadataFileCommand(original, request.owner(), request.reference(),
                AgentAvatarFileReferences.BIZ_TYPE, release.id(), release.definitionId(), AgentAvatarFileReferences.BIZ_ROLE,
                source.tenantId(), metadata.fileId(), metadata.fileCode(), metadata.filename(), metadata.contentType(),
                metadata.sizeBytes(), metadata.checksumSha256(), source.binding()));
    }
    private void requirePublication(SecurityContext original, Request request, AgentReleaseSnapshot release) {
        requireOwner(original, request);
        var state = service().inspect(original, request.owner(), request.resourceCode());
        var owner = io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(request.owner().appId(), request.owner().tenantId());
        if (state.root() == null || !state.root().id().equals(release.definitionId())
                || !releases.findExactHistory(owner, release.definitionId(), release.id()).map(AgentReleaseSnapshot::from).filter(release::equals).isPresent()
                || release.status() != AgentReleaseStatus.ACTIVE || !release.content().equals(request.content())
                || !Objects.equals(release.publishedBy(), original.actor().actorId())) throw denied();
        var key = new NativeInstallationJournal.Key("AGENT_RELEASE", request.owner(), request.resourceCode());
        if (request.operation() == Operation.INSTALL) {
            var publication = selections.publication(key, request.reference(), release.id()).orElseThrow(AgentReleaseAvatarPublicationAdapter::denied);
            Long selectedId = state.selected() == null ? null : state.selected().id();
            if (!publication.parentId().equals(release.definitionId()) || !publication.versionId().equals(release.id())
                    || !publication.versionDigest().equals(AgentReleaseInstallationService.digest(release))
                    || publication.disposition() == AgentPublicationDisposition.CURRENT && !Objects.equals(selectedId, release.id())
                    || publication.disposition() == AgentPublicationDisposition.PINNED && !Objects.equals(selectedId, publication.previousSelectedVersionId())) throw denied();
        } else if (!release.equals(state.selected())) throw denied();
        var fact = request.operation() == Operation.INSTALL ? journal.findInstallation(key, request.reference(), release.id())
                : journal.findRestorationByState(key, AgentReleaseInstallationService.digest(state));
        var action = fact.filter(value -> value.reference().equals(request.reference())
                && value.afterStateDigest().equals(AgentReleaseInstallationService.digest(state))).orElseThrow(AgentReleaseAvatarPublicationAdapter::denied);
        if (action.action() != (request.operation() == Operation.INSTALL ? NativeInstallationJournal.Action.INSTALL : NativeInstallationJournal.Action.RESTORE)) throw denied();
    }
    private Source source(SecurityContext original, Request request) {
        requireOwner(original, request);
        var id = request.content().conversationExperience().avatarFileId();
        if (id == null) throw denied();
        var scope = new InstallationMaterialRepository.Scope(original.appId(), original.tenantId(), request.reference().installationId(), request.reference().planRevision());
        var material = materials.findByNativeReference(scope, request.reference()).orElseThrow(AgentReleaseAvatarPublicationAdapter::denied);
        requireMaterial(original, request, material);
        var file = material.files().get("agent.release.avatar");
        if (file != null && file.fileId().equals(id)) {
            var key = new AttachmentTransfer.Key(original.appId(), request.reference().installationId(), material.artifact().ref().portableDigest(),
                    "agent.release.avatar", AttachmentTransfer.Purpose.MATERIALIZED, request.owner());
            var transfer = transfers.find(key, writeActive()).orElseThrow(AgentReleaseAvatarPublicationAdapter::denied);
            if (!transfer.key().equals(key) || transfer.state() != AttachmentTransfer.State.AVAILABLE || !file.equals(transfer.file())
                    || !file.tenantId().equals(transfer.storageTenantId())) throw denied();
            var expected = new ExpectedFileBinding(ReleaseAttachmentFileMutationGuard.BIZ_TYPE, transfer.id().toString(), ReleaseAttachmentFileMutationGuard.ROLE);
            var descriptor = file.descriptor();
            var source = new Source(file.tenantId(), new FileAccessMetadata(file.fileCode(), file.fileId(), descriptor.filename(),
                    descriptor.contentType(), descriptor.sizeBytes(), descriptor.checksumSha256()), expected);
            var current = writeActive() ? files.describeOwnedContentAccessForUpdate(command(original, source)) : files.describeOwnedContentAccess(command(original, source));
            if (!source.metadata().equals(current)) throw denied();
            return source;
        }
        if (request.operation() != Operation.RESTORE) throw denied();
        var row = definitions.findExactByCode(io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(request.owner().appId(), request.owner().tenantId()), request.resourceCode()).orElseThrow(AgentReleaseAvatarPublicationAdapter::denied);
        var expected = new ExpectedFileBinding(AgentAvatarFileReferences.BIZ_TYPE, row.id().toString(), AgentAvatarFileReferences.BIZ_ROLE);
        var current = files.describeOwnedContentSource(original, id, expected);
        var source = new Source(current.command().ownerTenantId(), current.metadata(), expected);
        if (!source.metadata().fileId().equals(id) || !current.command().context().equals(original) || !expected.equals(current.command().expectedBinding())) throw denied();
        AgentAvatarMediaTypes.requireSupported(source.metadata().contentType(), source.metadata().sizeBytes());
        if (source.metadata().checksumSha256() == null || !source.metadata().checksumSha256().matches("[0-9a-f]{64}")) throw denied();
        if (writeActive() && !source.metadata().equals(files.describeOwnedContentAccessForUpdate(command(original, source)))) throw denied();
        return source;
    }
    private void requireMaterial(SecurityContext original, Request request, InstallationMaterial material) {
        var key = material.artifact().ref().key();
        if (!material.nativeReference().equals(request.reference()) || !material.owner().equals(request.owner()) || !material.appId().equals(original.appId())
                || !material.operationTenantId().equals(original.tenantId()) || !key.resourceType().equals("AGENT_RELEASE")
                || !key.resourceCode().equals(request.resourceCode()) || !key.metadataScope().equals(request.owner().scope().name()) || !key.appCode().equals(original.appCode())) throw denied();
        var portable = AgentReleasePortableContent.decode(material.artifact().payloadJson());
        if (!portable.code().equals(request.resourceCode())) throw denied();
        var avatar = portable.content().conversationExperience().avatarAttachmentKey();
        if (avatar == null) {
            if (!material.files().isEmpty() || !material.artifact().attachments().isEmpty()) throw denied();
        } else {
            var file = material.files().get(avatar);
            if (file == null || material.files().size() != 1 || !file.sourceAppId().equals(original.appId())
                    || !material.artifact().attachments().equals(List.of(file.descriptor())) || !file.descriptor().purpose().equals("AGENT_AVATAR")) throw denied();
            AgentAvatarMediaTypes.requireSupported(file.descriptor().contentType(), file.descriptor().sizeBytes());
        }
    }
    private AgentReleaseInstallationService service() {
        var service = nativeService.get();
        if (service == null) throw denied();
        return service;
    }
    private void requireOwner(SecurityContext original, Request request) {
        var owner = request.owner();
        if (!java.util.Set.of(MetadataScope.APP, MetadataScope.TENANT).contains(owner.scope()) || !original.appId().equals(owner.appId())
                || original.actor().actorType() != PrincipalType.SYS_USER || original.authMethod() != AuthenticationMethod.BEARER
                || original.sessionId() == null || original.sessionId() <= 0) throw denied();
        var allowed = authority.requireAllowed(original, owner, "agent:definition:manage");
        if (allowed == null || !owner.equals(allowed.owner())) throw denied();
    }
    private static ReadOwnedFileContentCommand command(SecurityContext original, Source source) {
        return new ReadOwnedFileContentCommand(original, source.tenantId(), source.metadata().fileCode(), FileAccessAction.DOWNLOAD,
                source.binding(), Set.of(source.metadata().contentType()));
    }
    private String digest(Request request, Source source) { return json.digestValue(List.of(request.owner(), request.reference(), request.resourceCode(), request.operation(), source)); }
    private String noAvatar(Request request) { return json.digestValue(List.of(request.owner(), "NO_AVATAR")); }
    private static boolean writeActive() { return TransactionSynchronizationManager.isActualTransactionActive() && !TransactionSynchronizationManager.isCurrentTransactionReadOnly(); }
    private static void writeTransaction() { if (!writeActive()) throw denied(); }
    private static FileAccessDeniedException denied() { return new FileAccessDeniedException("Exact Agent release avatar material or native publication unavailable"); }
}
