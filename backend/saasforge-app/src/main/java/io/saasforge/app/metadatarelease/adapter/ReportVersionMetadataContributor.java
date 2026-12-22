package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.metadata.MetadataScope;

import java.time.Clock;
import io.saasforge.metadatarelease.core.model.PreparedArtifact;
import io.saasforge.metadatarelease.core.model.NativeCandidateRef;
import io.saasforge.metadatarelease.core.model.InstallInput;
import io.saasforge.metadata.installation.NativeMetadataRevision;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.CapabilityRequirement;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.MetadataValidationInput;
import io.saasforge.metadatarelease.core.model.InstallScope;
import io.saasforge.metadatarelease.core.model.InstalledArtifact;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ValidationIssue;
import io.saasforge.metadatarelease.core.model.ValidationReport;
import io.saasforge.metadatarelease.port.MetadataContributor;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.release.ReportMetadataReleaseService;
import io.saasforge.reporting.application.release.ReportPortableReferenceCodec;
import io.saasforge.reporting.application.renderer.ReportRendererCatalog;
import io.saasforge.reporting.domain.definition.ReportDefinitionPayload;
import io.saasforge.reporting.domain.definition.ReportVersion;
import io.saasforge.reporting.domain.plan.ReportDependency;
import io.saasforge.reporting.domain.plan.ReportDependencyType;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class ReportVersionMetadataContributor implements MetadataContributor {

    public static final String RESOURCE_TYPE = "REPORT_VERSION";
    private static final int SCHEMA_VERSION = 2;

    private final ReportMetadataReleaseService releases;
    private final ReportPortableReferenceCodec codec;
    private final ReportCanonicalJson reportJson;
    private final BiDatasetMetadataContributor datasets;
    private final BiMetricMetadataContributor metrics;
    private final ReportFrontendCapabilityCatalog frontendCapabilities;
    private final ReportRendererCatalog rendererCatalog;
    private final PortableArtifactJson portableJson;
    private final Clock clock;
    private final ObjectMapper objectMapper;

    public ReportVersionMetadataContributor(
            ReportMetadataReleaseService releases,
            ReportPortableReferenceCodec codec,
            ReportCanonicalJson reportJson,
            BiDatasetMetadataContributor datasets,
            BiMetricMetadataContributor metrics,
            ReportFrontendCapabilityCatalog frontendCapabilities,
            ReportRendererCatalog rendererCatalog,
            PortableArtifactJson portableJson,
            ObjectMapper objectMapper, Clock clock
    ) {
        this.clock = Objects.requireNonNull(clock,"clock");
        this.releases = Objects.requireNonNull(releases, "releases");
        this.codec = Objects.requireNonNull(codec, "codec");
        this.reportJson = Objects.requireNonNull(reportJson, "reportJson");
        this.datasets = Objects.requireNonNull(datasets, "datasets");
        this.metrics = Objects.requireNonNull(metrics, "metrics");
        this.frontendCapabilities = Objects.requireNonNull(
                frontendCapabilities, "frontendCapabilities");
        this.rendererCatalog = Objects.requireNonNull(rendererCatalog, "rendererCatalog");
        this.portableJson = Objects.requireNonNull(portableJson, "portableJson");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper").rebuild()
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    }

    @Override
    public MetadataTypeDescriptor descriptor() {
        return new MetadataTypeDescriptor(RESOURCE_TYPE, "REPORT", java.util.Set.of("APP"), SCHEMA_VERSION, "2",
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
        ReportMetadataReleaseService.ExportedReport content = releases.export(
                access.securityContext(), request.localVersionId());
        return artifact(access, request.key(), request.originDomain(), content);
    }

    @Override
    public PortableArtifact exportDependency(ReleaseAccess access, ArtifactRef reference) {
        requireKey(access, reference.key());
        ReportMetadataReleaseService.ExportedReport content = releases.export(
                access.securityContext(), reference.key().resourceCode(),
                parsePositive(reference.version()));
        PortableArtifact artifact = artifact(
                access, reference.key(), reference.originDomain(), content);
        if (!artifact.ref().equals(reference)) {
            throw failure("REPORT_RELEASE_IDENTITY_MISMATCH");
        }
        return artifact;
    }

    @Override
    public ValidationReport validate(InstallScope scope, MetadataValidationInput input) {
        try {
            Prepared prepared = prepare(scope, input);
            releases.validateInstallation(
                    scope.access().securityContext(), prepared.payload(), scope.installationId(),
                    prepared.content().compilerContract(), prepared.sourceDependencies());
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
            var nativeVersion = releases.seal(scope.access().securityContext(),content.content().parent(),
                    content.payload(),new io.saasforge.metadata.installation.NativeInstallationReference(
                            scope.installationId(), scope.planRevision(), input.material().materialDigest()),input.material().materialDigest(),
                    content.content().compilerContract(),content.sourceDependencies(), scope.access().requireExecutionFence());
            candidate = candidate(input,nativeVersion.reportDefinitionId(),nativeVersion.id(),
                    new NativeMetadataRevision.Counter(nativeVersion.versionNo()),nativeVersion.installedDigest());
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
        var version = releases.verifyPrepared(scope.access().securityContext(),new io.saasforge.metadata.installation.NativeInstallationReference(
                scope.installationId(), scope.planRevision(), prepared.material().materialDigest()),candidate.versionId());
        if (!version.reportDefinitionId().equals(candidate.resourceId()) || !version.installedDigest().equals(candidate.contentDigest())
                || !new NativeMetadataRevision.Counter(version.versionNo()).equals(candidate.revision()))
            throw new IllegalStateException("REPORT_RELEASE_CANDIDATE_CHANGED");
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
            ReportMetadataReleaseService.ExportedReport exported
    ) {
        if (!key.resourceCode().equals(exported.parent().code())) {
            throw failure("REPORT_RELEASE_RESOURCE_CODE_MISMATCH");
        }
        ReportDefinitionPayload pinned = reportJson.readDefinition(
                reportJson.readTree(exported.payloadJson()));
        Map<ReportPortableReferenceCodec.ReferenceKey, String> tokens = new LinkedHashMap<>();
        List<ArtifactRef> dependencyRefs = new ArrayList<>();
        exported.portableDependencies().entrySet().stream()
                .sorted(Map.Entry.comparingByKey(Comparator
                        .comparing(ReportPortableReferenceCodec.ReferenceKey::resourceType)
                        .thenComparing(ReportPortableReferenceCodec.ReferenceKey::localVersionId)))
                .forEach(entry -> {
                    ReportMetadataReleaseService.PortableDependency dependency = entry.getValue();
                    ArtifactKey dependencyKey = new ArtifactKey(
                            dependency.resourceType(), "APP", access.appCode(), null,
                            dependency.resourceCode());
                    PortableArtifact artifact = dependencyArtifact(
                            access, dependencyKey, originDomain, dependency.sourceRevision());
                    tokens.put(entry.getKey(), portableJson.canonicalJson(artifact.ref()));
                    dependencyRefs.add(artifact.ref());
                });
        dependencyRefs.sort(ArtifactRef.IDENTITY_COMPARATOR);
        List<SourceDependency> sourceDependencies = exported.dependencies().stream()
                .map(SourceDependency::new).sorted(Comparator.comparing(SourceDependency::identity))
                .toList();
        ReportContent content = new ReportContent(
                exported.parent(), exported.sourceRevision(),
                codec.export(pinned, tokens), exported.compilerContract(), sourceDependencies);
        List<CapabilityRequirement> capabilities = frontendCapabilities.requirements(
                pinned, rendererCatalog);
        String payload = portableJson.canonicalJson(content);
        String version = Integer.toString(exported.sourceRevision());
        String digest = portableJson.artifactDigest(
                key, originDomain, version, SCHEMA_VERSION, payload, dependencyRefs,
                List.of(), capabilities, java.util.List.of());
        return new PortableArtifact(
                new ArtifactRef(key, originDomain, version, digest), SCHEMA_VERSION,
                payload, dependencyRefs, List.of(), capabilities, java.util.List.of());
    }

    private PortableArtifact dependencyArtifact(
            ReleaseAccess access,
            ArtifactKey key,
            String originDomain,
            int revisionNo
    ) {
        return switch (key.resourceType()) {
            case BiDatasetMetadataContributor.RESOURCE_TYPE -> datasets.exportIdentity(
                    access, key, originDomain, revisionNo);
            case BiMetricMetadataContributor.RESOURCE_TYPE -> metrics.exportIdentity(
                    access, key, originDomain, revisionNo);
            default -> throw failure("REPORT_RELEASE_DEPENDENCY_TYPE_UNSUPPORTED");
        };
    }

    private Prepared prepare(InstallScope scope, MetadataValidationInput input) {
        requireKey(scope.access(), input.artifact().ref().key());
        requireIntegrity(input.artifact());
        ReportContent content = read(input.artifact().payloadJson());
        if (!input.artifact().ref().key().resourceCode().equals(content.parent().code())
                || !input.artifact().ref().version().equals(
                Integer.toString(content.sourceRevision()))) {
            throw failure("REPORT_RELEASE_IDENTITY_MISMATCH");
        }
        if (!input.dependencies().keySet().equals(Set.copyOf(input.artifact().dependencies()))
                || !input.artifact().environmentRequirements().isEmpty()) {
            throw failure("REPORT_RELEASE_INPUT_SET_MISMATCH");
        }
        Map<String, Long> targets = new LinkedHashMap<>();
        for (ArtifactRef dependency : input.artifact().dependencies()) {
            requireDependencyKey(scope.access(), dependency.key());
            InstalledArtifact installed = input.dependencies().get(dependency);
            if (installed == null) {
                throw failure("REPORT_RELEASE_DEPENDENCY_NOT_INSTALLED");
            }
            targets.put(portableJson.canonicalJson(dependency), installed.localVersionId());
        }
        ReportDefinitionPayload payload = codec.materialize(
                content.portableDefinitionJson(), targets);
        List<CapabilityRequirement> localCapabilities = frontendCapabilities.requirements(
                payload, rendererCatalog);
        if (!localCapabilities.equals(input.artifact().capabilities())) {
            throw failure("REPORT_RELEASE_RENDERER_DEPLOYMENT_MISMATCH");
        }
        List<ReportDependency> sourceDependencies = content.sourceDependencies().stream()
                .map(SourceDependency::toDomain).toList();
        return new Prepared(content, payload, sourceDependencies);
    }

    private void requireIntegrity(PortableArtifact artifact) {
        if (artifact.schemaVersion() != SCHEMA_VERSION) {
            throw failure("REPORT_RELEASE_SCHEMA_UNSUPPORTED");
        }
        ArtifactRef ref = artifact.ref();
        String actual = portableJson.artifactDigest(
                ref.key(), ref.originDomain(), ref.version(), artifact.schemaVersion(),
                artifact.payloadJson(), artifact.dependencies(), artifact.environmentRequirements(),
                artifact.capabilities(), java.util.List.of());
        if (!actual.equals(ref.portableDigest())) {
            throw failure("REPORT_RELEASE_DIGEST_MISMATCH");
        }
    }

    private ReportContent read(String payload) {
        try {
            return objectMapper.readValue(payload, ReportContent.class);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("REPORT_RELEASE_PAYLOAD_INVALID", exception);
        }
    }

    private String evidence(MetadataValidationInput input) {
        return portableJson.digestValue(Map.of(
                "artifact", input.artifact().ref(),
                "dependencies", input.dependencies(),
                "capabilities", input.artifact().capabilities()));
    }

    private static void requireKey(ReleaseAccess access, ArtifactKey key) {
        if (!RESOURCE_TYPE.equals(key.resourceType()) || !"APP".equals(key.metadataScope())
                || !access.appCode().equals(key.appCode())) {
            throw failure("REPORT_RELEASE_SCOPE_MISMATCH");
        }
    }

    private static void requireDependencyKey(ReleaseAccess access, ArtifactKey key) {
        if (!Set.of(
                        BiDatasetMetadataContributor.RESOURCE_TYPE,
                        BiMetricMetadataContributor.RESOURCE_TYPE)
                .contains(key.resourceType())
                || !"APP".equals(key.metadataScope())
                || !access.appCode().equals(key.appCode())) {
            throw failure("REPORT_RELEASE_DEPENDENCY_SCOPE_MISMATCH");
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
            throw new IllegalArgumentException("REPORT_RELEASE_VERSION_INVALID", exception);
        }
    }

    private static String code(RuntimeException exception) {
        String message = exception.getMessage();
        return message != null && message.matches("[A-Z0-9_:$.-]+")
                ? message : "REPORT_RELEASE_VALIDATION_FAILED";
    }

    private static IllegalStateException failure(String code) {
        return new IllegalStateException(code);
    }

    private record ReportContent(
            ReportMetadataReleaseService.ParentContent parent,
            int sourceRevision,
            String portableDefinitionJson,
            ReportMetadataReleaseService.CompilerContract compilerContract,
            List<SourceDependency> sourceDependencies
    ) {
        private ReportContent {
            Objects.requireNonNull(parent, "parent");
            Objects.requireNonNull(compilerContract, "compilerContract");
            sourceDependencies = List.copyOf(sourceDependencies);
        }
    }

    private record SourceDependency(
            ReportDependencyType dependencyType,
            String resourceKey,
            String version,
            String contentDigest
    ) {
        private SourceDependency(ReportDependency value) {
            this(value.dependencyType(), value.resourceKey(), value.version(), value.contentDigest());
        }

        private ReportDependency toDomain() {
            return new ReportDependency(
                    dependencyType, resourceKey, null, version, contentDigest);
        }

        private String identity() {
            return dependencyType + ":" + resourceKey + ":" + version + ":" + contentDigest;
        }
    }

    private record Prepared(
            ReportContent content,
            ReportDefinitionPayload payload,
            List<ReportDependency> sourceDependencies
    ) {
    }
}
