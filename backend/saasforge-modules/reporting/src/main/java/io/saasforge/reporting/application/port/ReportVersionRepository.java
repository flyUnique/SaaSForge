package io.saasforge.reporting.application.port;

import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.reporting.application.release.ReportMetadataReleaseService.ParentContent;

import io.saasforge.reporting.application.definition.ReportVersionPage;
import io.saasforge.reporting.domain.definition.ReportVersion;
import io.saasforge.reporting.domain.definition.ReportVersionStatus;

import java.util.Optional;

public interface ReportVersionRepository {
    void withdrawNative(ReportVersion version, long expectedVersionNo);
    void restorePublished(ReportVersion version, long expectedVersionNo);
    void insert(ReportVersion version);
    void insertSealed(ReportVersion version);
    void recordSeal(ReportVersion version, NativeInstallationReference installation, String stepKey, ParentContent parent);
    Optional<ParentContent> findInstalledParent(Long appId, Long installationId, Long versionId);
    Optional<ReportVersion> findById(Long appId, Long id);
    /**
     * Reads an immutable version after runtime authorization. SEALED implementations must verify
     * the matching App-scoped installation seal; this lookup does not grant execution admission.
     */
    default Optional<ReportVersion> findForRuntime(Long appId, Long versionId) {
        return findById(appId, versionId).filter(version ->
                version.status() == ReportVersionStatus.PUBLISHED
                        || version.status() == ReportVersionStatus.ARCHIVED);
    }
    Optional<ReportVersion> findByRevision(Long appId, Long reportDefinitionId, int revisionNo);
    Optional<ReportVersion> findInstalled(Long appId, Long installationId, Long versionId);
    Optional<ReportVersion> findInstalledByStep(Long appId, NativeInstallationReference installation, String stepKey);
    Optional<ReportVersion> findPrepared(Long appId, NativeInstallationReference installation, Long versionId);
    int nextRevisionNo(Long appId, Long reportDefinitionId);
    Optional<ReportVersion> findCurrentDraft(Long appId, Long reportDefinitionId);
    Optional<ReportVersion> findCurrentDraftForUpdate(Long appId, Long reportDefinitionId);
    ReportVersionPage pageByDefinition(Long appId, Long reportDefinitionId, int offset, int limit);
    void updateDraft(ReportVersion version, long expectedVersionNo);
    void saveValidation(ReportVersion version, long expectedVersionNo);
    void publish(ReportVersion version, long expectedVersionNo);
    void archive(ReportVersion version, long expectedVersionNo);
    void deleteDraft(Long appId, Long id, long expectedVersionNo);
}
