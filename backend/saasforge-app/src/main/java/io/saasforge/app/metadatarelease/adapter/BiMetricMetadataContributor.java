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
import io.saasforge.bi.domain.semantic.BiMetricVersion;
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

public final class BiMetricMetadataContributor implements MetadataContributor {

    public static final String RESOURCE_TYPE = "BI_METRIC_VERSION";
    private static final int SCHEMA_VERSION = 2;

    private final BiMetadataReleaseService releases;
    private final BiDatasetMetadataContributor datasets;
    private final PortableArtifactJson portableJson;
    private final Clock clock;
    private final ObjectMapper objectMapper;

    public BiMetricMetadataContributor(
            BiMetadataReleaseService releases,
            BiDatasetMetadataContributor datasets,
            PortableArtifactJson portableJson,
            ObjectMapper objectMapper, Clock clock
    ) {
        this.clock = Objects.requireNonNull(clock,"clock");
        this.releases = Objects.requireNonNull(releases, "releases");
        this.datasets = Objects.requireNonNull(datasets, "datasets");
        this.portableJson = Objects.requireNonNull(portableJson, "portableJson");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper").rebuild()
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    }

    @Override
    public MetadataTypeDescriptor descriptor() {
        return new MetadataTypeDescriptor(RESOURCE_TYPE, "BI_METRIC", java.util.Set.of("APP"), SCHEMA_VERSION, "2",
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
        BiPortableContent.Metric content = releases.exportMetric(
                access.securityContext(), request.localVersionId());
        return artifact(access, request.key(), request.originDomain(), content);
    }

    @Override
    public PortableArtifact exportDependency(ReleaseAccess access, ArtifactRef reference) {
        String[] identity = metricIdentity(reference.key().resourceCode());
        int revisionNo = parsePositive(reference.version());
        BiPortableContent.Metric content = releases.exportMetric(
                access.securityContext(), identity[0], identity[1], revisionNo);
        PortableArtifact artifact = artifact(
                access, reference.key(), reference.originDomain(), content);
        if (!artifact.ref().equals(reference)) {
            throw failure("BI_METRIC_RELEASE_IDENTITY_MISMATCH");
        }
        return artifact;
    }

    public PortableArtifact exportIdentity(
            ReleaseAccess access,
            ArtifactKey key,
            String originDomain,
            int revisionNo
    ) {
        requireKey(access, key);
        String[] identity = metricIdentity(key.resourceCode());
        BiPortableContent.Metric content = releases.exportMetric(
                access.securityContext(), identity[0], identity[1], revisionNo);
        return artifact(access, key, originDomain, content);
    }

    @Override
    public ValidationReport validate(InstallScope scope, MetadataValidationInput input) {
        try {
            Prepared prepared = prepare(scope, input);
            releases.validateMetric(
                    scope.access().securityContext(), prepared.content(),
                    prepared.dataset().localVersionId(), scope.installationId());
            return new ValidationReport(List.of(), evidence(input));
        } catch (RuntimeException exception) {
            String code = code(exception);
            String path = code.contains(":$") ? code.substring(code.indexOf(':') + 1) : "$.payload";
            return new ValidationReport(
                    List.of(new ValidationIssue(
                            code, input.artifact().ref().versionIdentity(), path)), evidence(input));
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
            var nativeVersion = releases.sealMetric(scope.access().securityContext(),content.content(),
                    content.dataset().localVersionId(),new io.saasforge.metadata.installation.NativeInstallationReference(scope.installationId(),scope.planRevision(),input.material().materialDigest()), scope.access().requireExecutionFence());
            candidate = candidate(input,nativeVersion.metricId(),nativeVersion.versionId(),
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
        var version = releases.verifyMetric(scope.access().securityContext(),scope.installationId(),candidate.versionId());
        if (!version.metricId().equals(candidate.resourceId()) || !version.contentDigest().equals(candidate.contentDigest())
                || !new NativeMetadataRevision.Counter(version.versionNo()).equals(candidate.revision()))
            throw new IllegalStateException("BI_METRIC_RELEASE_CANDIDATE_CHANGED");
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
            BiPortableContent.Metric content
    ) {
        if (!key.resourceCode().equals(resourceCode(content))) {
            throw failure("BI_METRIC_RELEASE_RESOURCE_CODE_MISMATCH");
        }
        ArtifactKey datasetKey = new ArtifactKey(
                BiDatasetMetadataContributor.RESOURCE_TYPE, "APP", access.appCode(), null,
                content.dataset().resourceCode());
        PortableArtifact dataset = datasets.exportIdentity(
                access, datasetKey, originDomain, content.dataset().revisionNo());
        String payload = portableJson.canonicalJson(content);
        String version = Integer.toString(content.sourceRevision());
        List<ArtifactRef> dependencies = List.of(dataset.ref());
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
        BiPortableContent.Metric content = read(input.artifact().payloadJson());
        if (!input.artifact().ref().key().resourceCode().equals(resourceCode(content))
                || !input.artifact().ref().version().equals(
                Integer.toString(content.sourceRevision()))) {
            throw failure("BI_METRIC_RELEASE_IDENTITY_MISMATCH");
        }
        InstalledArtifact dataset = input.dependencies().entrySet().stream()
                .filter(entry -> BiDatasetMetadataContributor.RESOURCE_TYPE.equals(
                        entry.getKey().key().resourceType()))
                .filter(entry -> content.dataset().resourceCode().equals(
                        entry.getKey().key().resourceCode()))
                .filter(entry -> Integer.toString(content.dataset().revisionNo()).equals(
                        entry.getKey().version()))
                .map(Map.Entry::getValue)
                .findFirst()
                .orElseThrow(() -> failure("BI_METRIC_RELEASE_DATASET_DEPENDENCY_REQUIRED"));
        return new Prepared(content, dataset);
    }

    private void requireIntegrity(PortableArtifact artifact) {
        if (artifact.schemaVersion() != SCHEMA_VERSION) {
            throw failure("BI_METRIC_RELEASE_SCHEMA_UNSUPPORTED");
        }
        ArtifactRef ref = artifact.ref();
        String actual = portableJson.artifactDigest(
                ref.key(), ref.originDomain(), ref.version(), artifact.schemaVersion(),
                artifact.payloadJson(), artifact.dependencies(), artifact.environmentRequirements(),
                artifact.capabilities(), java.util.List.of());
        if (!actual.equals(ref.portableDigest())) {
            throw failure("BI_METRIC_RELEASE_DIGEST_MISMATCH");
        }
    }

    private BiPortableContent.Metric read(String payload) {
        try {
            return objectMapper.readValue(payload, BiPortableContent.Metric.class);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("BI_METRIC_RELEASE_PAYLOAD_INVALID", exception);
        }
    }

    private String evidence(MetadataValidationInput input) {
        return portableJson.digestValue(Map.of(
                "artifact", input.artifact().ref(),
                "dependencies", input.dependencies()));
    }

    public static String resourceCode(BiPortableContent.Metric content) {
        return content.dataset().resourceCode() + "." + content.parent().code();
    }

    private static String[] metricIdentity(String resourceCode) {
        int separator = resourceCode.indexOf('.');
        if (separator <= 0 || separator == resourceCode.length() - 1) {
            throw failure("BI_METRIC_RELEASE_RESOURCE_CODE_INVALID");
        }
        return new String[]{
                resourceCode.substring(0, separator), resourceCode.substring(separator + 1)};
    }

    private static void requireKey(ReleaseAccess access, ArtifactKey key) {
        if (!RESOURCE_TYPE.equals(key.resourceType()) || !"APP".equals(key.metadataScope())
                || !access.appCode().equals(key.appCode())) {
            throw failure("BI_METRIC_RELEASE_SCOPE_MISMATCH");
        }
    }

    private static int parsePositive(String value) {
        try {
            int parsed = Integer.parseInt(value);
            if (parsed <= 0) {
                throw new NumberFormatException("not positive");
            }
            return parsed;
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("BI_METRIC_RELEASE_VERSION_INVALID", exception);
        }
    }

    private static String code(RuntimeException exception) {
        String message = exception.getMessage();
        return message != null && message.matches("[A-Z0-9_:$.-]+")
                ? message : "BI_METRIC_RELEASE_VALIDATION_FAILED";
    }

    private static IllegalStateException failure(String code) {
        return new IllegalStateException(code);
    }

    private record Prepared(
            BiPortableContent.Metric content,
            InstalledArtifact dataset
    ) {
    }
}
