package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.metadata.MetadataScope;

import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.bi.application.release.BiPortableContent;
import io.saasforge.bi.application.release.BiPreparedDependency;
import io.saasforge.bi.domain.version.BiValidationResult;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadata.installation.NativeMetadataRevision;
import io.saasforge.metadata.installation.NativeMetadataSelection;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.CapabilityRequirement;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.GateEvidence;
import io.saasforge.metadatarelease.core.model.InstallInput;
import io.saasforge.metadatarelease.core.model.InstallScope;
import io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor;
import io.saasforge.metadatarelease.core.model.MetadataValidationInput;
import io.saasforge.metadatarelease.core.model.NativeCandidateRef;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.PreparedArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ValidationIssue;
import io.saasforge.metadatarelease.core.model.ValidationReport;
import io.saasforge.metadatarelease.port.MetadataContributor;
import io.saasforge.security.SecurityContext;

import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Shared transport checks; each concrete adapter delegates full content and validation to its owner. */
abstract class AbstractBiMetadataContributor<C> implements MetadataContributor {
    protected final PortableArtifactJson json;
    private final String resourceType;
    private final Class<C> contentType;
    private final ObjectMapper mapper;
    private final Clock clock;

    AbstractBiMetadataContributor(String resourceType, Class<C> contentType, PortableArtifactJson json,
            ObjectMapper mapper, Clock clock) {
        this.resourceType = Objects.requireNonNull(resourceType);
        this.contentType = Objects.requireNonNull(contentType);
        this.json = Objects.requireNonNull(json);
        this.clock = Objects.requireNonNull(clock);
        this.mapper = Objects.requireNonNull(mapper).rebuild()
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
                .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
                .enable(tools.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();
    }

    @Override
    public final String resourceType() { return resourceType; }

    @Override
    public final MetadataTypeDescriptor descriptor() {
        return new MetadataTypeDescriptor(resourceType, resourceType, Set.of("APP"), 1, "1",
                MetadataTypeDescriptor.PreparationMode.NATIVE_CANDIDATE,
                MetadataTypeDescriptor.RollbackMode.NATIVE_GUARDED);
    }

    @Override
    public final PortableArtifact export(ReleaseAccess access, ExportRequest request) {
        requireKey(access, request.key());
        var content = exportContent(access.securityContext(), new NativeMetadataSelection(
                new NativeMetadataOwner(MetadataScope.APP, access.appId(), null), request.key().resourceCode(), request.localVersionId()));
        return artifact(access, request.key(), request.originDomain(), content);
    }

    public final PortableArtifact exportIdentity(ReleaseAccess access, ArtifactKey key, String originDomain, int revisionNo) {
        requireKey(access, key);
        var content = exportContent(access.securityContext(), key.resourceCode(), revisionNo);
        if (sourceRevision(content) != revisionNo) throw failure("IDENTITY_MISMATCH");
        return artifact(access, key, originDomain, content);
    }

    @Override
    public final PortableArtifact exportDependency(ReleaseAccess access, ArtifactRef reference) {
        int ordinal;
        try {
            ordinal = Integer.parseInt(reference.version());
        } catch (NumberFormatException failure) {
            throw new IllegalArgumentException("BI_RELEASE_VERSION_INVALID", failure);
        }
        var exported = exportIdentity(access, reference.key(), reference.originDomain(), ordinal);
        if (!exported.ref().equals(reference)) throw failure("IDENTITY_MISMATCH");
        return exported;
    }

    @Override
    public final ValidationReport validate(InstallScope scope, MetadataValidationInput input) {
        try {
            var content = read(scope.access(), input.artifact());
            if (!input.dependencies().keySet().equals(Set.copyOf(input.artifact().dependencies())))
                throw failure("DEPENDENCY_SET_MISMATCH");
            for (var source : sourceDependencies(content)) {
                exactReference(input.artifact(), source);
            }
            return new ValidationReport(List.of(), json.digestValue(input));
        } catch (IllegalArgumentException | IllegalStateException failure) {
            return rejected(input.artifact(), failure);
        }
    }

    @Override
    public final PreparedArtifact prepare(InstallScope scope, InstallInput input) {
        requireMaterial(scope, input);
        var preflight = validate(scope, input.nativeValidationInput());
        if (!preflight.valid()) return checked(scope, input, null, preflight);
        NativeCandidateRef candidate = input.previous().map(PreparedArtifact::candidate).orElse(null);
        try {
            var content = read(scope.access(), input.material().artifact());
            var providers = providers(input, content);
            var result = candidate == null ? prepareOwned(scope.access().securityContext(), input, content, providers, scope.access().requireExecutionFence())
                    : verifyOwned(scope.access().securityContext(), input, candidate, providers);
            var actual = candidate(input, result);
            if (candidate != null && !candidate.equals(actual)) throw failure("CANDIDATE_CHANGED");
            return checked(scope, input, actual, validation(input.material().artifact(), result.validation()));
        } catch (IllegalArgumentException | IllegalStateException failure) {
            return checked(scope, input, candidate, rejected(input.material().artifact(), failure));
        }
    }

    @Override
    public final ValidationReport verify(InstallScope scope, PreparedArtifact prepared) {
        var input = new InstallInput(prepared.material(), java.util.Optional.of(prepared));
        requireMaterial(scope, input);
        var candidate = Objects.requireNonNull(prepared.candidate(), "RELEASE_NATIVE_CANDIDATE_REQUIRED");
        var content = read(scope.access(), input.material().artifact());
        var actual = verifyOwned(scope.access().securityContext(), input, candidate, providers(input, content));
        if (!candidate.equals(candidate(input, actual))) throw failure("CANDIDATE_CHANGED");
        return validation(input.material().artifact(), actual.validation());
    }

    protected List<CapabilityRequirement> capabilities(C content) { return List.of(); }

    protected abstract C exportContent(SecurityContext context, NativeMetadataSelection selection);
    protected abstract C exportContent(SecurityContext context, String resourceCode, int revisionNo);
    protected abstract String resourceCode(C content);
    protected abstract int sourceRevision(C content);
    protected abstract List<BiPortableContent.Reference> sourceDependencies(C content);
    protected abstract PortableArtifact exportProvider(ReleaseAccess access, BiPortableContent.Reference reference, String origin);
    protected abstract OwnedCandidate prepareOwned(SecurityContext context, InstallInput input, C content, List<BiPreparedDependency> providers, io.saasforge.metadata.installation.NativeExecutionFence fence);
    protected abstract OwnedCandidate verifyOwned(SecurityContext context, InstallInput input, NativeCandidateRef candidate, List<BiPreparedDependency> providers);

    protected final ArtifactKey dependencyKey(ReleaseAccess access, BiPortableContent.Reference reference) {
        return new ArtifactKey(reference.resourceType(), "APP", access.appCode(), null, reference.resourceCode());
    }

    protected static NativeInstallationReference installation(InstallInput input) {
        var material = input.material();
        return new NativeInstallationReference(material.installationId(), material.planRevision(), material.materialDigest());
    }

    private PortableArtifact artifact(ReleaseAccess access, ArtifactKey key, String origin, C content) {
        if (!key.resourceCode().equals(resourceCode(content))) throw failure("IDENTITY_MISMATCH");
        var dependencies = sourceDependencies(content).stream().map(reference -> exportProvider(access, reference, origin).ref())
                .distinct().sorted(ArtifactRef.IDENTITY_COMPARATOR).toList();
        var capabilities = capabilities(content);
        String payload = json.canonicalJson(content);
        String ordinal = Integer.toString(sourceRevision(content));
        String digest = json.artifactDigest(key, origin, ordinal, descriptor().portableSchemaVersion(), payload,
                dependencies, List.of(), capabilities, List.of());
        return new PortableArtifact(new ArtifactRef(key, origin, ordinal, digest), descriptor().portableSchemaVersion(),
                payload, dependencies, List.of(), capabilities, List.of());
    }

    private C read(ReleaseAccess access, PortableArtifact artifact) {
        requireKey(access, artifact.ref().key());
        if (artifact.schemaVersion() != descriptor().portableSchemaVersion()) throw failure("SCHEMA_UNSUPPORTED");
        if (!artifact.environmentRequirements().isEmpty() || !artifact.attachments().isEmpty())
            throw failure("UNDECLARED_REQUIREMENT");
        var ref = artifact.ref();
        String digest = json.artifactDigest(ref.key(), ref.originDomain(), ref.version(), artifact.schemaVersion(),
                artifact.payloadJson(), artifact.dependencies(), artifact.environmentRequirements(), artifact.capabilities(), artifact.attachments());
        if (!digest.equals(ref.portableDigest())) throw failure("DIGEST_MISMATCH");
        try {
            C content = mapper.readValue(artifact.payloadJson(), contentType);
            if (!ref.key().resourceCode().equals(resourceCode(content)) || !ref.version().equals(Integer.toString(sourceRevision(content))))
                throw failure("IDENTITY_MISMATCH");
            if (artifact.dependencies().size() != sourceDependencies(content).stream().distinct().count())
                throw failure("DEPENDENCY_SET_MISMATCH");
            for (var dependency : sourceDependencies(content)) exactReference(artifact, dependency);
            if (!capabilities(content).equals(artifact.capabilities())) throw failure("CAPABILITY_MISMATCH");
            return content;
        } catch (JacksonException failure) {
            throw new IllegalArgumentException("BI_RELEASE_PAYLOAD_INVALID", failure);
        }
    }

    private List<BiPreparedDependency> providers(InstallInput input, C content) {
        return sourceDependencies(content).stream().distinct().map(source -> {
            var ref = exactReference(input.material().artifact(), source);
            var provider = input.material().dependencies().get(ref);
            if (provider == null || provider.candidate() == null || !provider.owner().equals(input.material().owner()))
                throw failure("DEPENDENCY_OWNER_MISMATCH");
            return new BiPreparedDependency(source, new NativeInstallationReference(provider.installationId(), provider.planRevision(),
                    provider.materialDigest()), provider.candidate().versionId());
        }).toList();
    }

    private static ArtifactRef exactReference(PortableArtifact artifact, BiPortableContent.Reference source) {
        var matches = artifact.dependencies().stream().filter(ref -> ref.key().resourceType().equals(source.resourceType())
                && ref.key().resourceCode().equals(source.resourceCode()) && ref.version().equals(Integer.toString(source.revisionNo()))
                && ref.key().metadataScope().equals("APP") && ref.key().appCode().equals(artifact.ref().key().appCode())
                && ref.originDomain().equals(artifact.ref().originDomain())).toList();
        if (matches.size() != 1) throw failure("DEPENDENCY_SET_MISMATCH");
        return matches.getFirst();
    }

    private void requireKey(ReleaseAccess access, ArtifactKey key) {
        if (!resourceType.equals(key.resourceType()) || !key.metadataScope().equals("APP") || !key.appCode().equals(access.appCode()))
            throw failure("SCOPE_MISMATCH");
    }

    private void requireMaterial(InstallScope scope, InstallInput input) {
        OwnedPreparationEvidence.requireScope(scope, input);
        if (!input.material().owner().equals(new NativeMetadataOwner(MetadataScope.APP, scope.access().appId(), null)))
            throw failure("OWNER_MISMATCH");
        input.previous().ifPresent(previous -> {
            if (previous.candidate() != null && !previous.candidate().belongsTo(input.material())) throw failure("CANDIDATE_CHANGED");
        });
    }

    private PreparedArtifact checked(InstallScope scope, InstallInput input, NativeCandidateRef candidate, ValidationReport validation) {
        return OwnedPreparationEvidence.checked(scope, input, candidate, validation, descriptor().contractVersion(),
                Set.of(GateEvidence.Kind.VALIDATION), clock);
    }

    private static NativeCandidateRef candidate(InstallInput input, OwnedCandidate candidate) {
        var material = input.material();
        return new NativeCandidateRef(material.id(), material.installationId(), material.planRevision(), material.artifact().ref(),
                material.owner(), material.materialDigest(), candidate.resourceId(), candidate.versionId(),
                new NativeMetadataRevision.Counter(candidate.revision()), candidate.contentDigest());
    }

    private ValidationReport validation(PortableArtifact artifact, BiValidationResult result) {
        var issues = result.issues().stream().map(issue -> new ValidationIssue(issue.code(), artifact.ref().versionIdentity(), issue.path())).toList();
        return new ValidationReport(issues, json.digestValue(result));
    }

    private ValidationReport rejected(PortableArtifact artifact, RuntimeException error) {
        String code = error.getMessage();
        if (code == null || !code.matches("[A-Z][A-Z0-9_:.$-]{0,199}")) throw error;
        if (code.contains("FORBIDDEN") || code.contains("PERMISSION")) throw error;
        return new ValidationReport(List.of(new ValidationIssue(code, artifact.ref().versionIdentity(), "$.payload")),
                json.digestValue(List.of(artifact.ref(), code)));
    }

    private static IllegalStateException failure(String code) { return new IllegalStateException("BI_RELEASE_" + code); }

    protected record OwnedCandidate(Long resourceId, Long versionId, long revision, String contentDigest, BiValidationResult validation) {
        protected OwnedCandidate {
            Objects.requireNonNull(validation);
            if (!contentDigest.equals(validation.validatedDigest())) throw failure("VALIDATION_SUBJECT_MISMATCH");
        }
    }
}
