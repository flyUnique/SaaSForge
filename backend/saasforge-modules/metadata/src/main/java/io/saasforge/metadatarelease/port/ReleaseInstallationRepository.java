package io.saasforge.metadatarelease.port;

import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.InstallationState;
import io.saasforge.metadatarelease.core.model.InstallScope;
import io.saasforge.metadatarelease.core.model.InstalledArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseBundle;
import io.saasforge.metadatarelease.core.model.PublicationStatus;
import io.saasforge.metadatarelease.core.model.ValidationReport;

import java.util.List;
import java.util.Map;
import java.util.Optional;

public interface ReleaseInstallationRepository {

    Optional<InstallationRecord> findInstallation(Long appId, Long installationId);

    boolean hasFormalApplication(Long appId, Long installationId);

    Map<Long, PublicationSummary> findPublicationSummaries(
            Long appId, List<Long> installationIds, String environmentCode, boolean routeReadable
    );

    record PublicationSummary(List<ArtifactRef> roots, PublicationStatus status, boolean pendingRevision) {
        public PublicationSummary {
            roots = List.copyOf(roots);
        }
    }

    List<InstallationRecord> findInstallations(Long appId, Long operationTenantId);

    long countInstallations(Long appId, Long operationTenantId);

    List<InstallationRecord> findInstallationPage(Long appId, Long operationTenantId, long offset, int limit);

    Optional<ReadySet> findReadySet(Long appId, Long installationId);

    ReleaseBundle loadBundle(Long appId, Long bundleId);

    Optional<PreflightSnapshot> findPreflight(Long appId, Long installationId, long planRevision);

    void replacePreflight(
            ReleaseAccess access,
            Long installationId,
            long expectedInstallationVersion,
            PreflightSnapshot snapshot,
            List<ArtifactRef> orderedArtifacts
    );

    Optional<InstallationStep> findNextReadyStep(
            Long appId,
            Long installationId,
            long planRevision
    );

    boolean claimStep(InstallScope scope, InstallationStep step, Long jobId, int jobAttempt);

    void recordInstalled(InstallScope scope, InstalledArtifact artifact, StepClaim claim);

    void updatePreparationState(InstallScope scope, InstallationState state);

    record StepClaim(Long stepId, ArtifactRef source, long stepRevision, Long jobId, int jobAttempt) {
        public StepClaim {
            if (stepId == null || stepId <= 0 || source == null || stepRevision <= 0 || jobId == null || jobId <= 0 || jobAttempt <= 0)
                throw new IllegalArgumentException("RELEASE_STEP_CLAIM_INVALID");
        }
    }

    Optional<InstalledArtifact> findInstalled(Long appId, Long installationId, ArtifactRef source);

    List<InstalledArtifact> findInstalled(Long appId, Long installationId);

    void failStep(
            InstallScope scope,
            StepClaim claim,
            String errorCode,
            String errorMessage
    );

    InstallationState completeInstallation(
            InstallScope scope,
            String releaseDomain,
            String setDigest
    );

    Optional<AdmissionRecord> findAdmission(
            Long appId,
            Long bindingId,
            String resourceType,
            Long localVersionId
    );

    record InstallationRecord(
            Long id,
            Long appId,
            Long bundleId,
            InstallationState state,
            long planRevision,
            String planDigest,
            String bindingSetDigest,
            String contentDigest,
            long versionNo,
            Long operationTenantId
    ) {
        public void requireScope(ReleaseAccess access) {
            if (!access.appId().equals(appId) || !access.operationTenantId().equals(operationTenantId)) {
                throw new IllegalArgumentException("METADATA_RELEASE_INSTALLATION_SCOPE_DENIED");
            }
        }
    }

    record ReadySet(Long id, Long installationId, String releaseDomain) {
    }

    record PreflightSnapshot(
            long planRevision,
            String planDigest,
            String bundleDigest,
            String bindingSetDigest,
            String capabilityDigest,
            String sourceMappingDigest,
            String targetBaselineDigest,
            String topologyDigest,
            Map<ArtifactRef, String> evidenceDigests,
            ValidationReport validationReport
    ) {
    }

    record InstallationStep(
            Long id,
            ArtifactRef source,
            long versionNo
    ) {
    }

    record AdmissionRecord(
            Long installationId,
            Long operationTenantId,
            int bundleSchemaVersion,
            int referenceSchemaVersion,
            InstallationState state,
            String resourceType,
            Long localVersionId,
            boolean releaseSetReady,
            boolean resourceAvailable
    ) {
    }
}
