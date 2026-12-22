package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.app.metadatarelease.adapter.file.ReleaseFileSourceProvider;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.OwnedFileContentSource;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.InstallationOwnerResolver;
import io.saasforge.metadatarelease.core.ReleaseAttachmentLimits;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.PortableAttachment;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.notification.application.MessageTemplateInstallationService;
import io.saasforge.notification.application.email.EmailTemplateStaticResources;
import io.saasforge.notification.application.release.MessageTemplatePortableContent;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/** Exact published native content and file roles; physical file ownership never substitutes for the original caller. */
public final class MessageTemplatePortableArtifactExporter implements ReleaseFileSourceProvider {
    private final MessageTemplateInstallationService templates;
    private final FileApplicationService files;
    private final OwnedMetadataSourceOwnerResolver owners;
    private final PortableArtifactJson json;
    private final MessageTemplatePortableContent codec = new MessageTemplatePortableContent();
    public MessageTemplatePortableArtifactExporter(MessageTemplateInstallationService templates, FileApplicationService files,
            IamAuthenticationService authentication, PortableArtifactJson json) {
        this.templates = Objects.requireNonNull(templates); this.files = Objects.requireNonNull(files);
        this.owners = new OwnedMetadataSourceOwnerResolver(authentication); this.json = Objects.requireNonNull(json);
    }
    @Override public String resourceType() { return "MESSAGE_TEMPLATE"; }
    public PortableArtifact export(ReleaseAccess original, ExportRequest request) {
        requireType(request.key().resourceType());
        var source = templates.export(original.securityContext(), owners.resolve(original, request.key()), request.key().resourceCode(), request.localVersionId());
        return artifact(original, request, source);
    }
    public PortableArtifact exportDependency(ReleaseAccess original, ArtifactRef reference) {
        var source = source(original, reference);
        var actual = artifact(original, new ExportRequest(reference.key(), source.template().id(), reference.originDomain()), source);
        if (!actual.ref().equals(reference)) throw changed();
        return actual;
    }
    @Override public SourceFile resolveSource(ReleaseAccess original, ArtifactRef reference, String logicalKey) {
        var artifact = exportDependency(original, reference);
        var source = source(original, reference);
        var exported = codec.export(source.definition());
        var slot = exported.content().references().stream().filter(value -> value.logicalKey().equals(logicalKey) && value.type().attachment())
                .findFirst().orElseThrow(MessageTemplatePortableArtifactExporter::changed);
        var expected = binding(source.template().id(), slot.type().purpose());
        var selected = ownedSource(original, source, exported.sourceValues().get(logicalKey), expected);
        var descriptor = artifact.attachments().stream().filter(value -> value.logicalKey().equals(logicalKey)).findFirst().orElseThrow(MessageTemplatePortableArtifactExporter::changed);
        if (!descriptor.equals(descriptor(logicalKey, slot.type().purpose(), selected.metadata()))) throw changed();
        return new SourceFile(selected.command().ownerTenantId(), selected.command().fileCode(), expected, descriptor, ReleaseAttachmentLimits.MAX_TOTAL_BYTES);
    }
    private PortableArtifact artifact(ReleaseAccess original, ExportRequest request, MessageTemplateInstallationService.Source source) {
        var exported = codec.export(source.definition());
        var attachments = exported.content().references().stream().filter(value -> value.type().attachment()).map(reference -> {
            var selected = ownedSource(original, source, exported.sourceValues().get(reference.logicalKey()),
                    binding(source.template().id(), reference.type().purpose()));
            return descriptor(reference.logicalKey(), reference.type().purpose(), selected.metadata());
        }).sorted(Comparator.comparing(PortableAttachment::logicalKey)).toList();
        String version = Integer.toString(source.template().version());
        var requirements = new java.util.ArrayList<>(MessageTemplateReleaseContracts.requirements(request.key(), request.originDomain(), version, source.definition(), exported.content()));
        if (request.key().metadataScope().equals("TENANT")) requirements.add(InstallationOwnerResolver.tenantRequirement(request.key()));
        var sortedRequirements = requirements.stream().sorted(Comparator.comparing(io.saasforge.metadatarelease.core.model.EnvironmentRequirement::logicalKey)).toList();
        var capabilities = List.of(MessageTemplateReleaseContracts.renderer());
        String payload = json.canonicalJson(exported.content());
        var digest = json.artifactDigest(request.key(), request.originDomain(), version, 1, payload, List.of(), sortedRequirements, capabilities, attachments);
        var artifact = new PortableArtifact(new ArtifactRef(request.key(), request.originDomain(), version, digest), 1, payload,
                List.of(), sortedRequirements, capabilities, attachments);
        ReleaseAttachmentLimits.defaults().validateArtifacts(List.of(artifact));
        return artifact;
    }
    private OwnedFileContentSource ownedSource(ReleaseAccess original, MessageTemplateInstallationService.Source source,
            String fileCode, ExpectedFileBinding expected) {
        var selected = files.describeOwnedContentSource(original.securityContext(), fileCode, expected);
        Long templateTenantId = source.template().tenantId();
        if (templateTenantId != null && !templateTenantId.equals(selected.command().ownerTenantId())) throw changed();
        return selected;
    }
    private MessageTemplateInstallationService.Source source(ReleaseAccess original, ArtifactRef reference) {
        requireType(reference.key().resourceType());
        if (!reference.version().matches("[1-9][0-9]{0,9}")) throw changed();
        try { return templates.exportBusinessVersion(original.securityContext(), owners.resolve(original, reference.key()), reference.key().resourceCode(),
                Integer.parseInt(reference.version())); }
        catch (NumberFormatException failure) { throw changed(); }
    }
    private static ExpectedFileBinding binding(Long version, String purpose) {
        return new ExpectedFileBinding(EmailTemplateStaticResources.BIZ_TYPE, version.toString(), EmailTemplateStaticResources.role(purpose));
    }
    private static PortableAttachment descriptor(String logicalKey, String purpose, io.saasforge.file.application.FileAccessMetadata file) {
        if (file.sizeBytes() == null) throw changed();
        return new PortableAttachment(logicalKey, purpose, file.filename(), file.contentType(), file.sizeBytes(), file.checksumSha256());
    }
    private void requireType(String type) { if (!resourceType().equals(type)) throw changed(); }
    private static IllegalArgumentException changed() { return new IllegalArgumentException("MESSAGE_TEMPLATE_RELEASE_SOURCE_CHANGED"); }
}
