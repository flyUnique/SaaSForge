package io.saasforge.reporting.application.port;

import io.saasforge.reporting.domain.definition.ReportViewType;
import io.saasforge.reporting.domain.share.ReportSnapshotShareStatus;
import io.saasforge.security.SecurityContext;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface ReportShareLinkPort {
    CreatedReportShareLink create(SecurityContext context, CreateReportShareLinkRequest request);
    ResolvedReportShareLink resolve(String token);
    ShareLinkPage pageByResource(SecurityContext context, ShareLinkResourceQuery query);
    Optional<ReportShareLinkView> findByResource(SecurityContext context, String resourceCode, Long shareLinkId);
    void revoke(SecurityContext context, Long shareLinkId, Long expectedVersionNo);

    record CreateReportShareLinkRequest(
            String resourceCode,
            Long reportDefinitionId,
            Long reportVersionId,
            String shareCode,
            Instant expiresAt,
            ReportViewType allowedViewType,
            boolean allowExport
    ) { }

    record CreatedReportShareLink(
            Long shareLinkId,
            String token,
            String shareCode,
            ReportSnapshotShareStatus status,
            Instant expiresAt,
            ReportViewType allowedViewType,
            boolean allowExport,
            Long versionNo
    ) { }

    record ResolvedReportShareLink(Long shareLinkId, Long appId, Long tenantId, String resourceCode,
                                   Long reportDefinitionId, Long reportVersionId, String shareCode,
                                   Instant expiresAt, ReportViewType allowedViewType,
                                   boolean allowExport, Long createdBy) { }

    record ShareLinkResourceQuery(String resourceCode, int limit, long offset) { }

    record ShareLinkPage(List<ReportShareLinkView> items, long total) { }

    record ReportShareLinkView(
            Long shareLinkId,
            String resourceCode,
            Long reportDefinitionId,
            Long reportVersionId,
            String shareCode,
            ReportSnapshotShareStatus status,
            Instant expiresAt,
            ReportViewType allowedViewType,
            boolean allowExport,
            Long createdBy,
            Long revokedBy,
            Instant createdAt,
            Instant updatedAt,
            Instant revokedAt,
            Long versionNo
    ) { }
}
