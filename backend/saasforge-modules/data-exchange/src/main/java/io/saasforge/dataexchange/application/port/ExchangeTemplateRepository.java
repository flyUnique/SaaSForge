package io.saasforge.dataexchange.application.port;

import io.saasforge.dataexchange.application.template.ExchangeTemplatePage;
import io.saasforge.dataexchange.application.template.ExchangeTemplatePageQuery;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.template.ExchangeTemplate;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;

import io.saasforge.metadata.installation.NativeMetadataOwner;

import java.util.Optional;
import java.time.Instant;

public interface ExchangeTemplateRepository {
    /** Owner discovery for an exact App/native version, before fresh owner authorization. */
    Optional<NativeMetadataOwner> findVersionOwner(Long appId, Long versionId);

    Optional<ExchangeTemplateVersion> findExactRevision(Long appId, Long ownerTenantId, Long resourceId, int revisionNo);
    boolean restoreSuperseded(Long appId, ExchangeTemplateVersion version,
            io.saasforge.dataexchange.domain.common.ExchangeVersionSupersession qualification);

    Optional<ExchangeTemplate> findOwnedByCode(NativeMetadataOwner owner, String resourceCode);

    /** Exact owner history: null ownerTenantId means this App's PLATFORM rows only. */
    java.util.List<ExchangeTemplateVersion> pageExactVersions(Long appId, Long ownerTenantId, Long resourceId, int offset, int limit);

    long countExactVersions(Long appId, Long ownerTenantId, Long resourceId);

    Optional<ExchangeTemplateVersion> findExactVersion(Long appId, Long ownerTenantId, Long resourceId, Long versionId);


    void saveTemplate(Long appId, ExchangeTemplate template);

    void createVersion(Long appId, ExchangeTemplateVersion version);

    void createPublishedCodeVersion(Long appId, ExchangeTemplateVersion version);

    boolean updateDraft(Long appId, ExchangeTemplateVersion version, String expectedContentDigest);

    boolean transitionVersion(
            Long appId,
            ExchangeTemplateVersion version,
            ExchangeVersionStatus expectedStatus,
            String expectedContentDigest
    );

    Optional<ExchangeTemplate> findForManagement(Long appId, Long tenantId, Long templateId);

    Optional<ExchangeTemplate> findAppShared(Long appId, Long templateId);

    Optional<ExchangeTemplateVersion> findVersionForManagement(Long appId, Long tenantId, Long versionId);

    Optional<ExchangeTemplate> findAppSharedByCode(Long appId, String templateCode);

    Optional<ExchangeTemplateVersion> findAppSharedVersion(Long appId, Long versionId);

    Optional<ExchangeTemplateVersion> findVersionByDigest(Long appId, Long templateId, String contentDigest);

    int nextVersionNo(Long appId, Long templateId);

    boolean compareAndSetCurrentPublishedVersion(
            Long appId,
            Long tenantId,
            Long templateId,
            Long expectedVersionId,
            Long newVersionId,
            Instant updatedAt
    );

    boolean compareAndSetAppSharedCurrentPublishedVersion(
            Long appId,
            Long templateId,
            Long expectedVersionId,
            Long newVersionId,
            Instant updatedAt
    );

    boolean updateEnabled(Long appId, Long tenantId, Long templateId, boolean enabled, Instant updatedAt);

    boolean updateAppSharedEnabled(Long appId, Long templateId, boolean enabled, Instant updatedAt);

    Optional<ExchangeTemplate> findVisibleByCode(Long appId, Long tenantId, String templateCode);

    Optional<ExchangeTemplateVersion> findVersion(Long appId, Long tenantId, Long versionId);

    ExchangeTemplatePage page(ExchangeTemplatePageQuery query);
}
