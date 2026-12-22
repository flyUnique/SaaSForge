package io.saasforge.metadatarelease.core.model;

import tools.jackson.databind.annotation.JsonSerialize;
import tools.jackson.databind.ser.std.ToStringSerializer;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.PreparationMode;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public record PreparedArtifact(InstallationMaterial material,PreparationMode mode,NativeCandidateRef candidate,
        Set<GateEvidence.Kind> requiredGates,List<GateEvidence> evidence,ValidationReport validation) {
    private static final PortableArtifactJson JSON = new PortableArtifactJson();

    public PreparedArtifact {
        Objects.requireNonNull(material,"material"); Objects.requireNonNull(mode,"mode");
        if (mode == PreparationMode.PORTABLE_MATERIAL && candidate != null) throw new IllegalArgumentException("RELEASE_PREPARATION_MODE_MISMATCH");
        if (candidate != null && !candidate.belongsTo(material)) throw new IllegalArgumentException("RELEASE_NATIVE_CANDIDATE_MATERIAL_MISMATCH");
        requiredGates = Set.copyOf(Objects.requireNonNull(requiredGates,"requiredGates"));
        if (!requiredGates.contains(GateEvidence.Kind.VALIDATION)) throw new IllegalArgumentException("RELEASE_VALIDATION_GATE_REQUIRED");
        evidence = List.copyOf(Objects.requireNonNull(evidence,"evidence"));
        if (evidence.size() > 1000 || evidence.stream().map(GateEvidence::id).distinct().count() != evidence.size())
            throw new IllegalArgumentException("RELEASE_GATE_EVIDENCE_SET_INVALID");
        Objects.requireNonNull(validation,"validation");
    }

    public GateEvidence.Subject subject() {
        return new GateEvidence.Subject(material.id(),material.installationId(),material.planRevision(),material.artifact().ref(),material.owner(),
                material.materialDigest(),candidate == null ? material.materialDigest() : JSON.digestValue(candidate),
                material.dependenciesDigest(),material.bindingDigest(),material.filesDigest());
    }

    public PreparationState state(Instant now) {
        Objects.requireNonNull(now,"now");
        if (!validation.valid()) return PreparationState.BLOCKED;
        if (mode == PreparationMode.NATIVE_CANDIDATE && candidate == null) return PreparationState.PREPARING;
        var expected = subject();
        var latestByKind = requiredGates.stream().collect(java.util.stream.Collectors.toMap(kind -> kind,
                kind -> evidence.stream().filter(proof -> proof.kind() == kind && proof.subject().equals(expected))
                        .max(Comparator.comparing(GateEvidence::issuedAt).thenComparing(GateEvidence::id))));
        if (latestByKind.values().stream().flatMap(java.util.Optional::stream)
                .anyMatch(proof -> proof.currentFor(expected, now) && proof.outcome() == GateEvidence.Outcome.REJECTED))
            return PreparationState.BLOCKED;
        for (var kind : requiredGates.stream().sorted().toList()) {
            var latest = latestByKind.get(kind).orElse(null);
            if (latest == null || !latest.currentFor(expected, now)) return pending(kind);
        }
        return PreparationState.READY;
    }

    private static PreparationState pending(GateEvidence.Kind kind) {
        return switch (kind) {
            case APPROVAL -> PreparationState.APPROVAL_REQUIRED;
            case PREVIEW -> PreparationState.PREVIEW_REQUIRED;
            default -> PreparationState.CHECK_REQUIRED;
        };
    }

    /** Dependencies may be compiled before approval/preview, but only after current native safety checks. */
    public boolean validatedForPlanning(Instant now) {
        if (!validation.valid() || (mode == PreparationMode.NATIVE_CANDIDATE && candidate == null) || state(now) == PreparationState.BLOCKED)
            return false;
        var expected = subject();
        return requiredGates.stream().filter(kind -> kind != GateEvidence.Kind.APPROVAL && kind != GateEvidence.Kind.PREVIEW).allMatch(kind ->
                evidence.stream().filter(proof -> proof.kind() == kind && proof.subject().equals(expected))
                        .max(Comparator.comparing(GateEvidence::issuedAt).thenComparing(GateEvidence::id))
                        .filter(proof -> proof.currentFor(expected,now) && proof.outcome() == GateEvidence.Outcome.PASSED).isPresent());
    }

    public Reference reference() {
        return new Reference(material.id(),material.installationId(),material.planRevision(),material.artifact().ref(),material.owner(),material.materialDigest(),mode,candidate);
    }

    public record Reference(
            @JsonSerialize(using = ToStringSerializer.class) Long materialId,
            @JsonSerialize(using = ToStringSerializer.class) Long installationId,
            long planRevision,
            ArtifactRef source,
            NativeMetadataOwner owner,
            String materialDigest,
            PreparationMode mode,
            NativeCandidateRef candidate
    ) {
        public Reference {
            materialId = ReleaseModelRules.positive(materialId,"materialId"); installationId = ReleaseModelRules.positive(installationId,"installationId");
            if (planRevision <= 0) throw new IllegalArgumentException("RELEASE_PREPARATION_REVISION_INVALID");
            Objects.requireNonNull(source,"source"); Objects.requireNonNull(owner,"owner"); Objects.requireNonNull(mode,"mode");
            if (!source.key().metadataScope().equals(owner.scope().name())) throw new IllegalArgumentException("RELEASE_PREPARATION_OWNER_MISMATCH");
            materialDigest = ReleaseModelRules.digest(materialDigest,"materialDigest");
            if (mode == PreparationMode.PORTABLE_MATERIAL && candidate != null) throw new IllegalArgumentException("RELEASE_PREPARATION_MODE_MISMATCH");
            if (candidate != null && (!materialId.equals(candidate.materialId()) || !installationId.equals(candidate.installationId())
                    || planRevision != candidate.planRevision() || !source.equals(candidate.source()) || !owner.equals(candidate.owner())
                    || !materialDigest.equals(candidate.materialDigest()))) throw new IllegalArgumentException("RELEASE_NATIVE_CANDIDATE_MATERIAL_MISMATCH");
        }
    }
}
