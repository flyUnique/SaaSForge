package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.app.document.file.DocumentInstallationFileAdapter;
import io.saasforge.app.metadatarelease.adapter.file.ReleaseFileSourceProvider;
import io.saasforge.document.application.DocumentTemplateInstallationService;
import io.saasforge.document.domain.DocumentTemplateIdentity;
import io.saasforge.document.domain.DocumentTemplatePortableContent;
import io.saasforge.document.domain.DocumentTemplateType;
import io.saasforge.document.domain.DocumentTemplateFileLimits;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.CapabilityRequirement;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.PortableAttachment;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Exact published native revision and explicit business ordinal; source file locations stay local. */
public final class DocumentPortableArtifactExporter implements ReleaseFileSourceProvider {
    private final DocumentTemplateInstallationService service;
    private final FileApplicationService files;
    private final PortableArtifactJson json;
    public DocumentPortableArtifactExporter(DocumentTemplateInstallationService service, FileApplicationService files, PortableArtifactJson json) {
        this.service = Objects.requireNonNull(service); this.files = Objects.requireNonNull(files); this.json = Objects.requireNonNull(json);
    }
    @Override public String resourceType() { return "DOCUMENT_TEMPLATE"; }
    public PortableArtifact export(ReleaseAccess access, ExportRequest request) {
        var owner = owner(access, request.key());
        return artifact(access, request.key(), request.originDomain(), service.describePublication(access.securityContext(), owner,
                DocumentTemplateIdentity.parseResourceCode(request.key().resourceCode()), request.localVersionId()));
    }
    public PortableArtifact exportDependency(ReleaseAccess access, ArtifactRef reference) {
        var actual = artifact(access, reference.key(), reference.originDomain(), source(access, reference));
        if (!actual.ref().equals(reference)) throw changed(); return actual;
    }
    @Override public SourceFile resolveSource(ReleaseAccess access, ArtifactRef reference, String logicalKey) {
        if (!DocumentInstallationFileAdapter.SOURCE_LOGICAL_KEY.equals(logicalKey)) throw changed();
        var artifact = exportDependency(access, reference); var source = source(access, reference); var template = source.content().template();
        var binding = binding(template.id());
        var selected = files.describeOwnedContentSource(access.securityContext(), template.source().fileCode(), binding);
        if (!selected.command().ownerTenantId().equals(template.source().fileTenantId())) throw changed();
        var descriptor = descriptor(selected.metadata());
        if (!artifact.attachments().equals(List.of(descriptor))) throw changed();
        return new SourceFile(selected.command().ownerTenantId(), template.source().fileCode(), binding, descriptor, DocumentTemplateFileLimits.MAXIMUM_SOURCE_BYTES);
    }
    public static CapabilityRequirement renderer(DocumentTemplateType type) {
        var json = new PortableArtifactJson();
        return new CapabilityRequirement("DOCUMENT_RENDERER", type.name(), "1", json.digestValue(Map.of("type", type.name(), "mapping", "ATOMIC", "validation", "TARGET_NATIVE")));
    }
    private DocumentTemplateInstallationService.Source source(ReleaseAccess access, ArtifactRef reference) {
        var owner = owner(access, reference.key());
        if (!reference.version().matches("[1-9][0-9]{0,18}")) throw changed();
        try { return service.describePublicationVersion(access.securityContext(), owner, DocumentTemplateIdentity.parseResourceCode(reference.key().resourceCode()), Long.parseLong(reference.version())); }
        catch (NumberFormatException failure) { throw changed(); }
    }
    private PortableArtifact artifact(ReleaseAccess access, ArtifactKey key, String origin, DocumentTemplateInstallationService.Source source) {
        var template = source.content().template(); var content = DocumentTemplatePortableContent.from(source.content());
        if (!content.identity().resourceCode().equals(key.resourceCode())) throw changed();
        var selected = files.describeOwnedContentSource(access.securityContext(), template.source().fileCode(), binding(template.id()));
        if (!selected.command().ownerTenantId().equals(template.source().fileTenantId())) throw changed();
        var descriptor = descriptor(selected.metadata());
        if (!descriptor.checksumSha256().equals(content.checksumSha256()) || !descriptor.contentType().equals(content.contentType())) throw changed();
        String payload = json.canonicalJson(content); String version = Long.toString(source.revision().revisionNo());
        var capabilities = List.of(renderer(template.templateType())); var attachments = List.of(descriptor);
        String digest = json.artifactDigest(key, origin, version, 1, payload, List.of(), List.of(), capabilities, attachments);
        return new PortableArtifact(new ArtifactRef(key, origin, version, digest), 1, payload, List.of(), List.of(), capabilities, attachments);
    }
    private static NativeMetadataOwner owner(ReleaseAccess access, ArtifactKey key) {
        if (!"DOCUMENT_TEMPLATE".equals(key.resourceType()) || !"APP".equals(key.metadataScope()) || !access.appCode().equals(key.appCode()) || key.tenantCode() != null) throw changed();
        return new NativeMetadataOwner(MetadataScope.APP, access.appId(), null);
    }
    private static ExpectedFileBinding binding(Long root) { return new ExpectedFileBinding("DOCUMENT_TEMPLATE", root.toString(), "SOURCE_FILE"); }
    private static PortableAttachment descriptor(io.saasforge.file.application.FileAccessMetadata file) {
        if (file.sizeBytes() == null || file.sizeBytes() > DocumentTemplateFileLimits.MAXIMUM_SOURCE_BYTES) throw changed();
        return new PortableAttachment(DocumentInstallationFileAdapter.SOURCE_LOGICAL_KEY, DocumentInstallationFileAdapter.SOURCE_PURPOSE,
                file.filename(), file.contentType(), file.sizeBytes(), file.checksumSha256());
    }
    private static IllegalArgumentException changed() { return new IllegalArgumentException("DOCUMENT_RELEASE_SOURCE_CHANGED"); }
}
