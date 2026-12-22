package io.saasforge.iam.core.initialization;

import io.saasforge.security.PrincipalType;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface IamTenantAppInitializationRepository {
    record Publication(Long appId, Long templateId, Long versionId, String snapshotJson, String digest,
            PrincipalType actorType, Long actorId, Instant publishedAt) { }
    List<IamTenantAppInitializationTemplateVersion> listExactVersions(Long appId,Long templateId);
    void lockApp(Long appId);
    void recordPublication(Publication publication);
    Optional<Publication> findPublication(Long appId, Long templateId, Long versionId);

    Optional<IamTenantAppInitializationTemplate> findExactTemplate(Long appId, Long templateId);
    Optional<IamTenantAppInitializationTemplate> lockExactTemplate(Long appId, Long templateId);
    List<IamTenantAppInitializationTemplateVersion> pageExactVersions(Long appId, Long templateId, int offset, int limit);
    long countExactVersions(Long appId, Long templateId);
    Optional<IamTenantAppInitializationTemplateVersion> findExactVersion(Long appId, Long templateId, Long versionId);


    void saveTemplate(IamTenantAppInitializationTemplate template);

    Optional<IamTenantAppInitializationTemplate> findTemplateById(Long templateId);

    Optional<IamTenantAppInitializationTemplate> findTemplateByAppIdAndCode(Long appId, String templateCode);

    List<IamTenantAppInitializationTemplate> findTemplatesByAppId(Long appId);

    default Optional<IamTenantAppInitializationTemplate> findActiveTemplateByAppId(Long appId) {
        return findTemplatesByAppId(appId).stream()
                .filter(template -> template.status() == IamTenantAppInitializationTemplateStatus.ACTIVE)
                .findFirst();
    }

    void saveTemplateVersion(IamTenantAppInitializationTemplateVersion version);

    Optional<IamTenantAppInitializationTemplateVersion> findTemplateVersionById(Long appId, Long versionId);

    Optional<IamTenantAppInitializationTemplateVersion> findActiveVersionByAppId(Long appId);

    List<IamTenantAppInitializationTemplateVersion> findTemplateVersionsByTemplateId(Long appId, Long templateId);

    void activateTemplateVersion(
            Long templateId,
            Long versionId,
            PrincipalType updatedByType,
            Long updatedById,
            Instant now
    );

    boolean existsExecutionByTemplateVersionId(Long versionId);

    void deleteTemplateVersion(Long templateId, Long versionId);

    void saveExecution(IamTenantAppInitializationExecution execution);

    Optional<IamTenantAppInitializationExecution> findExecutionById(Long executionId);

    Optional<IamTenantAppInitializationExecution> findExecutionByIdempotencyKey(Long tenantId, String idempotencyKey);
}
