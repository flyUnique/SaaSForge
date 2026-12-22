package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.bi.application.release.BiPortableContent;

import java.util.Set;
import java.time.Clock;
import io.saasforge.metadatarelease.core.model.PreparedArtifact;
import io.saasforge.metadatarelease.core.model.NativeCandidateRef;
import io.saasforge.metadatarelease.core.model.InstallInput;
import io.saasforge.metadata.installation.NativeMetadataRevision;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.bi.application.release.BiMetadataReleaseService;
import io.saasforge.bi.domain.dataset.BiDatasetVersion;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.MetadataValidationInput;
import io.saasforge.metadatarelease.core.model.InstallScope;
import io.saasforge.metadatarelease.core.model.InstalledArtifact;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ValidationIssue;
import io.saasforge.metadatarelease.core.model.ValidationReport;
import io.saasforge.metadatarelease.port.MetadataContributor;

import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class BiDatasetMetadataContributor implements MetadataContributor {

    public static final String RESOURCE_TYPE = "BI_DATASET_VERSION";
    private static final int SCHEMA_VERSION = 3;

    private final BiMetadataReleaseService releases;
    private final ExchangePortableArtifactExporter queries;
    private final PortableArtifactJson portableJson;
    private final Clock clock;
    private final ObjectMapper objectMapper;

    public BiDatasetMetadataContributor(
            BiMetadataReleaseService releases,
            ExchangePortableArtifactExporter queries,
            PortableArtifactJson portableJson,
            ObjectMapper objectMapper, Clock clock
    ) {
        this.clock = Objects.requireNonNull(clock,"clock");
        this.releases = Objects.requireNonNull(releases, "releases");
        this.queries = Objects.requireNonNull(queries, "queries");
        this.portableJson = Objects.requireNonNull(portableJson, "portableJson");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper").rebuild()
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    }

    @Override
    public MetadataTypeDescriptor descriptor() {
        return new MetadataTypeDescriptor(RESOURCE_TYPE, "BI_DATASET", java.util.Set.of("APP"), SCHEMA_VERSION, "3",
                MetadataTypeDescriptor.PreparationMode.NATIVE_CANDIDATE,
                MetadataTypeDescriptor.RollbackMode.NATIVE_GUARDED);
    }

    @Override
    public String resourceType() {
        return RESOURCE_TYPE;
    }

    @Override
    public PortableArtifact export(ReleaseAccess access, ExportRequest request) {
        requireKey(access, request.key());
        BiPortableContent.Dataset content = releases.exportDataset(
                access.securityContext(), request.localVersionId());
        return artifact(access, request.key(), request.originDomain(), content);
    }

    public PortableArtifact exportIdentity(
            ReleaseAccess access,
            ArtifactKey key,
            String originDomain,
            int revisionNo
    ) {
        requireKey(access, key);
        BiPortableContent.Dataset content = releases.exportDataset(
                access.securityContext(), key.resourceCode(), revisionNo);
        return artifact(access, key, originDomain, content);
    }

    @Override
    public PortableArtifact exportDependency(ReleaseAccess access, ArtifactRef reference) {
        int revisionNo = parsePositive(reference.version(), "BI_DATASET_RELEASE_VERSION_INVALID");
        PortableArtifact artifact = exportIdentity(
                access, reference.key(), reference.originDomain(), revisionNo);
        if (!artifact.ref().equals(reference)) {
            throw failure("BI_DATASET_RELEASE_IDENTITY_MISMATCH");
        }
        return artifact;
    }

    @Override
    public ValidationReport validate(InstallScope scope, MetadataValidationInput input) {
        try {
            Prepared prepared = prepare(scope, input);
            releases.validateDataset(
                    scope.access().securityContext(), prepared.content(),
                    prepared.query().localVersionId(), new io.saasforge.metadata.installation.NativeInstallationReference(
                            scope.installationId(), scope.planRevision(), prepared.query().preparation().materialDigest()), scope.access().requireExecutionFence());
            return new ValidationReport(List.of(), evidence(input));
        } catch (RuntimeException exception) {
            return invalid(input, exception);
        }
    }

    @Override
    public PreparedArtifact prepare(InstallScope scope, InstallInput input) {
        OwnedPreparationEvidence.requireScope(scope,input);
        if (!input.material().owner().scope().equals(MetadataScope.APP) || !input.material().owner().appId().equals(scope.access().appId()))
            throw new IllegalArgumentException("RELEASE_PREPARATION_OWNER_MISMATCH");
        var validationInput = input.nativeValidationInput();
        var validation = validate(scope,validationInput);
        NativeCandidateRef candidate = input.previous().map(PreparedArtifact::candidate).orElse(null);
        if (!validation.valid()) return OwnedPreparationEvidence.checked(scope,input,candidate,validation,descriptor().contractVersion(),Set.of(io.saasforge.metadatarelease.core.model.GateEvidence.Kind.VALIDATION),clock);
        if (candidate == null) {
            var content = prepare(scope,validationInput);
            var nativeVersion = releases.sealDataset(scope.access().securityContext(),content.content(),
                    content.query().localVersionId(),new io.saasforge.metadata.installation.NativeInstallationReference(scope.installationId(),scope.planRevision(),input.material().materialDigest()), scope.access().requireExecutionFence());
            candidate = candidate(input,nativeVersion.datasetId(),nativeVersion.versionId(),
                    new NativeMetadataRevision.Counter(nativeVersion.versionNo()),nativeVersion.contentDigest());
        }
        var prepared = new PreparedArtifact(input.material(),descriptor().preparationMode(),candidate,
                Set.of(io.saasforge.metadatarelease.core.model.GateEvidence.Kind.VALIDATION),java.util.List.of(),validation);
        return OwnedPreparationEvidence.checked(scope,input,candidate,verify(scope,prepared),descriptor().contractVersion(),Set.of(io.saasforge.metadatarelease.core.model.GateEvidence.Kind.VALIDATION),clock);
    }

    @Override
    public ValidationReport verify(InstallScope scope, PreparedArtifact prepared) {
        OwnedPreparationEvidence.requireScope(scope,new InstallInput(prepared.material(),java.util.Optional.of(prepared)));
        var candidate = Objects.requireNonNull(prepared.candidate(),"RELEASE_NATIVE_CANDIDATE_REQUIRED");
        if (!candidate.belongsTo(prepared.material()) || !RESOURCE_TYPE.equals(candidate.source().key().resourceType())
                || !candidate.installationId().equals(scope.installationId()) || candidate.planRevision() != scope.planRevision()
                || !candidate.owner().appId().equals(scope.access().appId()))
            throw new IllegalArgumentException("RELEASE_PREPARATION_SCOPE_MISMATCH");
        var version = releases.verifyDataset(scope.access().securityContext(),scope.installationId(),candidate.versionId());
        if (!version.datasetId().equals(candidate.resourceId()) || !version.contentDigest().equals(candidate.contentDigest())
                || !new NativeMetadataRevision.Counter(version.versionNo()).equals(candidate.revision()))
            throw new IllegalStateException("BI_DATASET_RELEASE_CANDIDATE_CHANGED");
        return new ValidationReport(java.util.List.of(),portableJson.digestValue(candidate));
    }

    private static NativeCandidateRef candidate(InstallInput input, Long resourceId, Long versionId,
            NativeMetadataRevision revision, String contentDigest) {
        var material = input.material();
        return new NativeCandidateRef(material.id(),material.installationId(),material.planRevision(),material.artifact().ref(),
                material.owner(),material.materialDigest(),resourceId,versionId,revision,contentDigest);
    }

    private PortableArtifact artifact(
            ReleaseAccess access,
            ArtifactKey key,
            String originDomain,
            BiPortableContent.Dataset content
    ) {
        if (!key.resourceCode().equals(content.parent().code())) {
            throw failure("BI_DATASET_RELEASE_RESOURCE_CODE_MISMATCH");
        }
        ArtifactKey queryKey = new ArtifactKey(
                "EXCHANGE_QUERY_VERSION", "APP", access.appCode(), null,
                content.query().resourceCode());
        PortableArtifact query = queries.exportIdentity(
                access, queryKey, originDomain, content.query().revisionNo());
        String payload = portableJson.canonicalJson(content);
        String version = Integer.toString(content.sourceRevision());
        List<ArtifactRef> dependencies = List.of(query.ref());
        String digest = portableJson.artifactDigest(
                key, originDomain, version, SCHEMA_VERSION, payload, dependencies,
                List.of(), List.of(), java.util.List.of());
        return new PortableArtifact(
                new ArtifactRef(key, originDomain, version, digest), SCHEMA_VERSION,
                payload, dependencies, List.of(), List.of(), java.util.List.of());
    }

    private Prepared prepare(InstallScope scope, MetadataValidationInput input) {
        requireKey(scope.access(), input.artifact().ref().key());
        requireIntegrity(input.artifact());
        BiPortableContent.Dataset content = read(input.artifact().payloadJson());
        if (!input.artifact().ref().key().resourceCode().equals(content.parent().code())
                || !input.artifact().ref().version().equals(
                Integer.toString(content.sourceRevision()))) {
            throw failure("BI_DATASET_RELEASE_IDENTITY_MISMATCH");
        }
        InstalledArtifact query = dependency(
                input, "EXCHANGE_QUERY_VERSION",
                content.query().resourceCode(), content.query().revisionNo());
        return new Prepared(content, query);
    }

    private InstalledArtifact dependency(
            MetadataValidationInput input,
            String type,
            String code,
            int revisionNo
    ) {
        return input.dependencies().entrySet().stream()
                .filter(entry -> type.equals(entry.getKey().key().resourceType()))
                .filter(entry -> code.equals(entry.getKey().key().resourceCode()))
                .filter(entry -> Integer.toString(revisionNo).equals(entry.getKey().version()))
                .map(Map.Entry::getValue)
                .findFirst()
                .orElseThrow(() -> failure("BI_DATASET_RELEASE_QUERY_DEPENDENCY_REQUIRED"));
    }

    private void requireIntegrity(PortableArtifact artifact) {
        if (artifact.schemaVersion() != SCHEMA_VERSION) {
            throw failure("BI_DATASET_RELEASE_SCHEMA_UNSUPPORTED");
        }
        ArtifactRef ref = artifact.ref();
        String actual = portableJson.artifactDigest(
                ref.key(), ref.originDomain(), ref.version(), artifact.schemaVersion(),
                artifact.payloadJson(), artifact.dependencies(), artifact.environmentRequirements(),
                artifact.capabilities(), java.util.List.of());
        if (!actual.equals(ref.portableDigest())) {
            throw failure("BI_DATASET_RELEASE_DIGEST_MISMATCH");
        }
    }

    private BiPortableContent.Dataset read(String payload) {
        try {
            return objectMapper.readValue(payload, BiPortableContent.Dataset.class);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("BI_DATASET_RELEASE_PAYLOAD_INVALID", exception);
        }
    }

    private ValidationReport invalid(MetadataValidationInput input, RuntimeException exception) {
        String code = code(exception, "BI_DATASET_RELEASE_VALIDATION_FAILED");
        String path = code.contains(":$") ? code.substring(code.indexOf(':') + 1) : "$.payload";
        return new ValidationReport(
                List.of(new ValidationIssue(code, input.artifact().ref().versionIdentity(), path)),
                evidence(input));
    }

    private String evidence(MetadataValidationInput input) {
        return portableJson.digestValue(Map.of(
                "artifact", input.artifact().ref(),
                "dependencies", input.dependencies()));
    }

    private static void requireKey(ReleaseAccess access, ArtifactKey key) {
        if (!RESOURCE_TYPE.equals(key.resourceType()) || !"APP".equals(key.metadataScope())
                || !access.appCode().equals(key.appCode())) {
            throw failure("BI_DATASET_RELEASE_SCOPE_MISMATCH");
        }
    }

    private static int parsePositive(String value, String code) {
        try {
            int parsed = Integer.parseInt(value);
            if (parsed <= 0) {
                throw new NumberFormatException("not positive");
            }
            return parsed;
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException(code, exception);
        }
    }

    private static String code(RuntimeException exception, String fallback) {
        String message = exception.getMessage();
        return message != null && message.matches("[A-Z0-9_:$.-]+") ? message : fallback;
    }

    private static IllegalStateException failure(String code) {
        return new IllegalStateException(code);
    }

    private record Prepared(
            BiPortableContent.Dataset content,
            InstalledArtifact query
    ) {
    }
}
