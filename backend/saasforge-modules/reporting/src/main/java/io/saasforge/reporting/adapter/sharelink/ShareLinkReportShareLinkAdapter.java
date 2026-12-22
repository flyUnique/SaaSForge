package io.saasforge.reporting.adapter.sharelink;

import io.saasforge.common.json.LongValueContract;
import io.saasforge.reporting.application.port.ReportShareLinkPort;
import io.saasforge.reporting.domain.definition.ReportViewType;
import io.saasforge.reporting.domain.share.ReportSnapshotShareStatus;
import io.saasforge.security.SecurityContext;
import io.saasforge.sharelink.application.CreateResourceShareLinkCommand;
import io.saasforge.sharelink.application.FindResourceShareLinkQuery;
import io.saasforge.sharelink.application.ListResourceShareLinksQuery;
import io.saasforge.sharelink.application.ResourceShareLinkApplicationService;
import io.saasforge.sharelink.application.ResourceShareLinkView;
import io.saasforge.sharelink.application.RevokeResourceShareLinkCommand;
import io.saasforge.sharelink.domain.ResourceShareLinkStatus;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class ShareLinkReportShareLinkAdapter implements ReportShareLinkPort {

    private static final int PAYLOAD_SCHEMA_VERSION = 1;
    private static final String SCENARIO = "REPORT_SNAPSHOT_VIEW";
    private static final String RESOURCE_TYPE = "REPORT_SNAPSHOT";

    private final ResourceShareLinkApplicationService service;

    public ShareLinkReportShareLinkAdapter(ResourceShareLinkApplicationService service) {
        this.service = Objects.requireNonNull(service, "service");
    }

    @Override
    public CreatedReportShareLink create(SecurityContext context, CreateReportShareLinkRequest request) {
        Objects.requireNonNull(request, "request");
        var created = service.create(context, new CreateResourceShareLinkCommand(
                SCENARIO,
                RESOURCE_TYPE,
                request.resourceCode(),
                request.reportVersionId(),
                null,
                request.expiresAt(),
                payload(request)));
        return new CreatedReportShareLink(
                created.shareLinkId(),
                created.shareToken(),
                request.shareCode(),
                ReportSnapshotShareStatus.ACTIVE,
                created.expiresAt(),
                request.allowedViewType(),
                request.allowExport(),
                created.versionNo());
    }

    @Override
    public ResolvedReportShareLink resolve(String token) {
        var resolved = service.resolve(token, SCENARIO, RESOURCE_TYPE);
        ReportingSharePayload payload = parsePayload(resolved.extensionPayload());
        return new ResolvedReportShareLink(
                resolved.shareLinkId(),
                resolved.appId(),
                resolved.tenantId(),
                resolved.resourceCode(),
                payload.reportDefinitionId(),
                payload.reportVersionId(),
                payload.shareCode(),
                resolved.expiresAt(),
                payload.allowedViewType(),
                payload.allowExport(),
                resolved.createdBy());
    }

    @Override
    public ShareLinkPage pageByResource(SecurityContext context, ShareLinkResourceQuery query) {
        Objects.requireNonNull(query, "query");
        var page = service.pageByResource(context, new ListResourceShareLinksQuery(
                SCENARIO,
                RESOURCE_TYPE,
                query.resourceCode(),
                query.limit(),
                query.offset()));
        return new ShareLinkPage(
                page.items().stream().map(ShareLinkReportShareLinkAdapter::view).toList(),
                page.total());
    }

    @Override
    public Optional<ReportShareLinkView> findByResource(
            SecurityContext context,
            String resourceCode,
            Long shareLinkId
    ) {
        return service.findByResource(context, new FindResourceShareLinkQuery(
                        shareLinkId,
                        SCENARIO,
                        RESOURCE_TYPE,
                        resourceCode))
                .map(ShareLinkReportShareLinkAdapter::view);
    }

    @Override
    public void revoke(SecurityContext context, Long shareLinkId, Long expectedVersionNo) {
        service.revoke(context, new RevokeResourceShareLinkCommand(shareLinkId, expectedVersionNo));
    }

    private static ReportShareLinkView view(ResourceShareLinkView source) {
        ReportingSharePayload payload = parsePayload(source.extensionPayload());
        return new ReportShareLinkView(
                source.shareLinkId(),
                source.resourceCode(),
                payload.reportDefinitionId(),
                payload.reportVersionId(),
                payload.shareCode(),
                status(source.status()),
                source.expiresAt(),
                payload.allowedViewType(),
                payload.allowExport(),
                source.createdBy(),
                source.revokedBy(),
                source.createdAt(),
                source.updatedAt(),
                source.revokedAt(),
                source.versionNo());
    }

    private static Map<String, Object> payload(CreateReportShareLinkRequest request) {
        return Map.of(
                "schemaVersion", PAYLOAD_SCHEMA_VERSION,
                "reportDefinitionId", request.reportDefinitionId().toString(),
                "reportVersionId", request.reportVersionId().toString(),
                "allowedViewType", request.allowedViewType().name(),
                "allowExport", request.allowExport(),
                "shareCode", request.shareCode());
    }

    private static ReportingSharePayload parsePayload(Map<String, Object> payload) {
        Objects.requireNonNull(payload, "payload");
        int schemaVersion = integer(payload.get("schemaVersion"));
        if (schemaVersion != PAYLOAD_SCHEMA_VERSION) {
            throw new IllegalStateException("report share payload schema version is unsupported");
        }
        Long reportDefinitionId = positiveLong(payload.get("reportDefinitionId"), "reportDefinitionId");
        Long reportVersionId = positiveLong(payload.get("reportVersionId"), "reportVersionId");
        ReportViewType allowedViewType = ReportViewType.valueOf(text(payload.get("allowedViewType"), "allowedViewType"));
        if (!(payload.get("allowExport") instanceof Boolean allowExport)) {
            throw new IllegalStateException("report share payload allowExport is invalid");
        }
        String shareCode = text(payload.get("shareCode"), "shareCode");
        return new ReportingSharePayload(reportDefinitionId, reportVersionId, shareCode, allowedViewType, allowExport);
    }

    private static int integer(Object value) {
        if (value instanceof Integer integer) {
            return integer;
        }
        throw new IllegalStateException("report share payload schemaVersion is invalid");
    }

    private static Long positiveLong(Object value, String fieldName) {
        try {
            return LongValueContract.positiveString(value, fieldName);
        } catch (IllegalArgumentException invalid) {
            throw new IllegalStateException("report share payload " + fieldName + " is invalid", invalid);
        }
    }

    private static String text(Object value, String fieldName) {
        if (!(value instanceof String text) || text.isBlank()) {
            throw new IllegalStateException("report share payload " + fieldName + " is invalid");
        }
        return text;
    }

    private static ReportSnapshotShareStatus status(ResourceShareLinkStatus status) {
        return switch (status) {
            case ACTIVE -> ReportSnapshotShareStatus.ACTIVE;
            case REVOKED -> ReportSnapshotShareStatus.REVOKED;
        };
    }

    private record ReportingSharePayload(
            Long reportDefinitionId,
            Long reportVersionId,
            String shareCode,
            ReportViewType allowedViewType,
            boolean allowExport
    ) {
    }
}
