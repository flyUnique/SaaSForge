package io.saasforge.metadatarelease.port;

import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.GateEvidence;
import io.saasforge.metadatarelease.core.model.InstallationMaterial;
import io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.PreparationMode;
import io.saasforge.metadatarelease.core.model.NativeCandidateRef;
import io.saasforge.metadatarelease.core.model.PreparedArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Immutable technical facts. Mutations require the coordinator's short database transaction. */
public interface InstallationMaterialRepository {
    void create(InstallationMaterial material, PreparationMode mode);
    Optional<InstallationMaterial> find(Scope scope, ArtifactRef source);
    Optional<InstallationMaterial> findByNativeReference(Scope scope, io.saasforge.metadata.installation.NativeInstallationReference reference);
    Optional<InstallationMaterial> findById(Scope scope, Long materialId);
    List<InstallationMaterial> list(Scope scope);
    PreparationMode mode(Scope scope, Long materialId);
    void associateCandidate(InstallationMaterial material, NativeCandidateRef candidate);
    List<NativeCandidateRef> candidates(Scope scope, Long materialId);
    void appendEvidence(InstallationMaterial material, GateEvidence evidence);
    List<GateEvidence> evidence(Scope scope, Long materialId);
    void recordPreparation(PreparedArtifact prepared, ReleaseActor executor, Instant preparedAt);
    Optional<PreparedArtifact> prepared(Scope scope, Long materialId);

    record Scope(Long appId, Long operationTenantId, Long installationId, long planRevision) {
        public Scope {
            if (appId == null || appId <= 0 || operationTenantId == null || operationTenantId <= 0
                    || installationId == null || installationId <= 0 || planRevision <= 0)
                throw new IllegalArgumentException("RELEASE_MATERIAL_SCOPE_INVALID");
        }
        public static Scope of(InstallationMaterial material) {
            return new Scope(material.appId(), material.operationTenantId(), material.installationId(), material.planRevision());
        }
    }
}
