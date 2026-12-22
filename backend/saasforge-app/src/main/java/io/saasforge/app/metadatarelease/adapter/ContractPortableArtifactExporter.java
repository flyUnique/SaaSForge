package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.contract.application.ContractSigningIdentityApplicationService;
import io.saasforge.contract.application.ContractSigningIdentityCatalog;
import io.saasforge.contract.application.ContractTemplateInstallationService;
import io.saasforge.contract.domain.ContractTemplateDefinition;
import io.saasforge.contract.port.ContractTemplatePublicationRepository;
import io.saasforge.document.application.DocumentTemplateInstallationService;
import io.saasforge.document.domain.DocumentTemplateIdentity;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.ArtifactBindingKeys;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.CapabilityRequirement;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Exact native publication and qualified immutable document dependency; current environment identities become typed requirements. */
public final class ContractPortableArtifactExporter {
    private final ContractTemplateInstallationService contracts;
    private final DocumentTemplateInstallationService documents;
    private final DocumentPortableArtifactExporter documentExporter;
    private final ContractSigningIdentityApplicationService identities;
    private final PortableArtifactJson json;
    public ContractPortableArtifactExporter(ContractTemplateInstallationService contracts, DocumentTemplateInstallationService documents,
            DocumentPortableArtifactExporter documentExporter, ContractSigningIdentityApplicationService identities, PortableArtifactJson json) {
        this.contracts = Objects.requireNonNull(contracts); this.documents = Objects.requireNonNull(documents);
        this.documentExporter = Objects.requireNonNull(documentExporter); this.identities = Objects.requireNonNull(identities); this.json = Objects.requireNonNull(json);
    }
    public PortableArtifact export(ReleaseAccess access, ExportRequest request) {
        var owner = owner(access, request.key());
        return artifact(access, request.key(), request.originDomain(), contracts.describePublication(access.securityContext(), owner,
                request.key().resourceCode(), request.localVersionId()));
    }
    public PortableArtifact exportDependency(ReleaseAccess access, ArtifactRef reference) {
        var owner = owner(access, reference.key());
        if (!reference.version().matches("[1-9][0-9]{0,9}")) throw invalid();
        final int version;
        try { version = Integer.parseInt(reference.version()); } catch (NumberFormatException failure) { throw invalid(); }
        var actual = artifact(access, reference.key(), reference.originDomain(), contracts.describePublicationVersion(access.securityContext(), owner,
                reference.key().resourceCode(), version));
        if (!actual.ref().equals(reference)) throw invalid();
        return actual;
    }
    private PortableArtifact artifact(ReleaseAccess access, ArtifactKey key, String origin, ContractTemplatePublicationRepository.Publication source) {
        var definition = source.content(); var pin = definition.document();
        var document = documents.describePublicationById(access.securityContext(), owner(access, key), pin.templateId(), pin.revisionId());
        var content = document.content();
        var mapping = content.mappings().stream().filter(value -> value.id().equals(pin.mappingId())).findFirst().orElseThrow(ContractPortableArtifactExporter::invalid);
        var identity = new DocumentTemplateIdentity(content.template().templateCode(), content.template().templateVersion());
        var documentKey = new ArtifactKey("DOCUMENT_TEMPLATE", "APP", access.appCode(), null, identity.resourceCode());
        var dependency = documentExporter.export(access, new ExportRequest(documentKey, document.revision().id(), origin)).ref();
        var payload = json.canonicalJson(ContractPortableContent.from(definition, dependency, mapping.mappingCode()));
        if (payload.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 256 * 1024) throw invalid();
        var requirements = requirements(definition, identities.listCatalog(access.securityContext(), true));
        var capabilities = List.of(previewCapability(content.template().templateType().name()));
        var version = Integer.toString(source.businessVersion());
        requirements = ArtifactBindingKeys.qualifyRequirements(key, origin, version, requirements);
        var digest = json.artifactDigest(key, origin, version, 1, payload, List.of(dependency), requirements, capabilities, List.of());
        return new PortableArtifact(new ArtifactRef(key, origin, version, digest), 1, payload, List.of(dependency), requirements, capabilities, List.of());
    }
    public static CapabilityRequirement previewCapability(String documentType) {
        return new CapabilityRequirement("CONTRACT_PREVIEW", documentType, "1", new PortableArtifactJson().digestValue(
                Map.of("documentType", documentType, "validation", "TARGET_NATIVE", "proof", "ACTUAL_JOB_FILE_LEASE")));
    }
    private List<EnvironmentRequirement> requirements(ContractTemplateDefinition definition, ContractSigningIdentityCatalog catalog) {
        List<EnvironmentRequirement> result = new ArrayList<>();
        var options = definition.options();
        for (int index = 0; index < options.entities().size(); index++) {
            var id = options.entities().get(index).referenceId();
            var entity = catalog.entities().stream().filter(value -> value.id().equals(id)).findFirst().orElseThrow(ContractPortableArtifactExporter::invalid);
            result.add(requirement("entity", index, "SIGNING_ENTITY", "jurisdiction", entity.jurisdiction()));
        }
        for (int index = 0; index < options.signers().size(); index++) {
            var id = options.signers().get(index).referenceId();
            var authorization = catalog.authorizations().stream().filter(value -> value.id().equals(id)).findFirst().orElseThrow(ContractPortableArtifactExporter::invalid);
            result.add(requirement("signer", index, "SIGNING_SIGNER", "capacity", authorization.capacity().name()));
        }
        for (int index = 0; index < options.seals().size(); index++) {
            var id = options.seals().get(index).referenceId();
            var seal = catalog.seals().stream().filter(value -> value.id().equals(id)).findFirst().orElseThrow(ContractPortableArtifactExporter::invalid);
            result.add(requirement("seal", index, "SIGNING_SEAL", "purpose", seal.purpose()));
        }
        return List.copyOf(result);
    }
    private EnvironmentRequirement requirement(String category, int index, String kind, String field, String value) {
        var contract = json.canonicalJson(Map.of("schemaVersion", 1, field, value));
        return new EnvironmentRequirement("signing." + category + "." + index, kind, contract, json.digest(contract));
    }
    private static NativeMetadataOwner owner(ReleaseAccess access, ArtifactKey key) {
        if (!"CONTRACT_TEMPLATE".equals(key.resourceType()) || !"APP".equals(key.metadataScope()) || !access.appCode().equals(key.appCode()) || key.tenantCode() != null) throw invalid();
        return new NativeMetadataOwner(MetadataScope.APP, access.appId(), null);
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("CONTRACT_RELEASE_SOURCE_INVALID"); }
}
