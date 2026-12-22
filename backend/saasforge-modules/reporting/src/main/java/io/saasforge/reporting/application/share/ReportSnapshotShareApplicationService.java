package io.saasforge.reporting.application.share;

import io.saasforge.reporting.application.common.ReportAccessPolicy;
import io.saasforge.reporting.application.common.ReportingEventContexts;
import io.saasforge.reporting.application.common.ReportingErrorCode;
import io.saasforge.reporting.application.common.ReportingPermissionCodes;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.application.execution.ReportRendererSnapshotView;
import io.saasforge.reporting.application.execution.ReportRegionPage;
import io.saasforge.reporting.application.execution.ReportSlotPage;
import io.saasforge.reporting.application.execution.ReportSnapshotAccessAuthorizer;
import io.saasforge.reporting.application.port.ReportNotificationPort;
import io.saasforge.reporting.application.port.ReportResultSnapshotRepository;
import io.saasforge.reporting.application.port.ReportShareLinkPort;
import io.saasforge.reporting.application.port.ReportSnapshotStore;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import io.saasforge.reporting.domain.definition.ReportViewType;
import io.saasforge.reporting.domain.definition.ReportVersion;
import io.saasforge.reporting.domain.definition.ReportVersionStatus;
import io.saasforge.reporting.domain.event.ReportingEventPayloads;
import io.saasforge.reporting.domain.execution.ReportResultSnapshot;
import io.saasforge.reporting.domain.execution.ReportSnapshotExternalPayload;
import io.saasforge.reporting.domain.execution.ReportSnapshotManifest;
import io.saasforge.reporting.domain.execution.ReportSnapshotPayload;
import io.saasforge.reporting.domain.share.ReportSnapshotShareStatus;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public class ReportSnapshotShareApplicationService {

    private static final Duration DEFAULT_TTL = Duration.ofDays(7);
    private static final Duration MAX_TTL = Duration.ofDays(30);

    private final ReportAccessPolicy accessPolicy;
    private final ReportSnapshotAccessAuthorizer authorizer;
    private final ReportResultSnapshotRepository snapshots;
    private final ReportShareLinkPort links;
    private final ReportSnapshotStore snapshotStore;
    private final ReportVersionRepository versions;
    private final Clock clock;
    private final ReportNotificationPort notifications;

    public ReportSnapshotShareApplicationService(
            ReportAccessPolicy accessPolicy,
            ReportSnapshotAccessAuthorizer authorizer,
            ReportResultSnapshotRepository snapshots,
            ReportShareLinkPort links,
            ReportSnapshotStore snapshotStore,
            ReportVersionRepository versions,
            Clock clock,
            ReportNotificationPort notifications
    ) {
        this.accessPolicy = Objects.requireNonNull(accessPolicy, "accessPolicy");
        this.authorizer = Objects.requireNonNull(authorizer, "authorizer");
        this.snapshots = Objects.requireNonNull(snapshots, "snapshots");
        this.links = Objects.requireNonNull(links, "links");
        this.snapshotStore = Objects.requireNonNull(snapshotStore, "snapshotStore");
        this.versions = Objects.requireNonNull(versions, "versions");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.notifications = Objects.requireNonNull(notifications, "notifications");
    }

    @Transactional
    public ShareView create(SecurityContext context, CreateReportSnapshotShareCommand command) {
        accessPolicy.requireRuntime(context, ReportingPermissionCodes.SNAPSHOT_SHARE);
        if (command == null || command.snapshotId() == null || command.snapshotId() <= 0) {
            invalid();
        }
        Instant now = clock.instant();
        Instant expiresAt = command.expiresAt() == null ? now.plus(DEFAULT_TTL) : command.expiresAt();
        if (!expiresAt.isAfter(now) || expiresAt.isAfter(now.plus(MAX_TTL))) {
            expiryInvalid();
        }
        ReportResultSnapshot snapshot = authorizeSnapshotView(context, command.snapshotId());
        ReportViewType snapshotViewType = publishedVersion(snapshot).payload().presentation().viewType();
        if (command.allowedViewType() != null && command.allowedViewType() != snapshotViewType) {
            viewTypeMismatch();
        }
        ReportViewType allowedViewType = snapshotViewType;
        String shareCode = "RS-" + snapshot.id();
        ReportShareLinkPort.CreatedReportShareLink link = links.create(context,
                new ReportShareLinkPort.CreateReportShareLinkRequest(
                        snapshot.id().toString(),
                        snapshot.reportDefinitionId(),
                        snapshot.reportVersionId(),
                        shareCode,
                        expiresAt,
                        allowedViewType,
                        false));
        String eventTraceId = ReportingEventContexts.effectiveTraceId(context.traceId());
        notifications.publish(ReportingEventContexts.from(context),
                ReportingEventPayloads.shareCreated(
                        link.shareLinkId(),
                        snapshot.id(),
                        snapshot.reportDefinitionId(),
                        snapshot.reportVersionId(),
                        link.status(),
                        context.actor().actorId(),
                        eventTraceId));
        return shareView(link, snapshot.id());
    }

    @Transactional(readOnly = true)
    public SharePage list(SecurityContext context, Long snapshotId, int limit, long offset) {
        accessPolicy.requireRuntime(context, ReportingPermissionCodes.SNAPSHOT_SHARE);
        authorizeSnapshotView(context, snapshotId);
        ReportShareLinkPort.ShareLinkPage page = links.pageByResource(
                context,
                new ReportShareLinkPort.ShareLinkResourceQuery(snapshotId.toString(), limit, offset));
        return new SharePage(page.items().stream().map(ReportSnapshotShareApplicationService::shareView).toList(),
                page.total());
    }

    @Transactional
    public ShareView revoke(SecurityContext context, Long snapshotId, Long shareId, Long expectedVersionNo) {
        accessPolicy.requireRuntime(context, ReportingPermissionCodes.SNAPSHOT_SHARE);
        authorizeSnapshotView(context, snapshotId);
        ReportShareLinkPort.ReportShareLinkView link = findShareLink(
                context,
                snapshotId,
                shareId)
                .orElseThrow(this::notFound);
        links.revoke(context, link.shareLinkId(), expectedVersionNo);
        return new ShareView(
                link.shareLinkId(),
                snapshotId,
                link.shareCode(),
                ReportSnapshotShareStatus.REVOKED,
                link.expiresAt(),
                link.allowedViewType(),
                link.allowExport(),
                link.versionNo() + 1,
                null);
    }

    @Transactional(readOnly = true)
    public SharedReportSnapshotView resolvePublicViewer(String token) {
        PublicSnapshotGrant grant = resolvePublicGrant(token);
        return publicView(grant, snapshotStore.readViewerPayload(grant.snapshot()));
    }

    @Transactional(readOnly = true)
    public ReportRegionPage pagePublicRegion(String token, String regionKey, int pageNo, int pageSize) {
        requirePageBounds(pageNo, pageSize);
        PublicSnapshotGrant grant = resolvePublicGrant(token);
        if (regionKey == null || !grant.snapshot().manifest().repeatRegionRowCounts().containsKey(regionKey)) {
            throw notFound();
        }
        return snapshotStore.pageRegion(grant.snapshot(), regionKey, pageNo, pageSize);
    }

    @Transactional(readOnly = true)
    public ReportSlotPage pagePublicSlot(String token, String slotKey, int pageNo, int pageSize) {
        requirePageBounds(pageNo, pageSize);
        PublicSnapshotGrant grant = resolvePublicGrant(token);
        return snapshotStore.pageTable(grant.snapshot(), slotKey, pageNo, pageSize);
    }

    private PublicSnapshotGrant resolvePublicGrant(String token) {
        ReportShareLinkPort.ResolvedReportShareLink link = resolveShareLink(token);
        Long snapshotId = parseSnapshotId(link.resourceCode());
        ReportResultSnapshot snapshot = snapshot(link.appId(), link.tenantId(), snapshotId);
        requireResolvedGrant(link, snapshot);
        ReportVersion version = publishedVersion(snapshot);
        if (version.payload().presentation().viewType() != link.allowedViewType()) {
            throw notFound();
        }
        return new PublicSnapshotGrant(link, snapshot, version);
    }

    private SharedReportSnapshotView publicView(PublicSnapshotGrant grant, ReportSnapshotPayload payload) {
        ReportResultSnapshot snapshot = grant.snapshot();
        ReportVersion version = grant.version();
        ReportSnapshotManifest manifest = snapshot.manifest();
        ReportRendererSnapshotView view = new ReportRendererSnapshotView(
                snapshot.id(),
                snapshot.reportDefinitionId(),
                snapshot.reportVersionId(),
                version.payload().presentation(),
                new ReportRendererSnapshotView.Manifest(
                        manifest.schemaVersion(),
                        manifest.executionId(),
                        manifest.reportDefinitionId(),
                        manifest.reportVersionId(),
                        manifest.definitionContentDigest(),
                        manifest.compiledPlanDigest(),
                        manifest.compilerVersion(),
                        manifest.executedAt(),
                        manifest.zoneId().getId(),
                        manifest.locale().toLanguageTag(),
                        Map.of(),
                        manifest.slotSchemas(),
                        manifest.repeatRegionRowCounts(),
                        manifest.externalPayloads().stream()
                                .map(ReportSnapshotShareApplicationService::external)
                                .toList(),
                        null,
                        null,
                        manifest.encodedPayloadBytes()),
                payload.cellValues(),
                payload.slotResults(),
                manifest.locale().toLanguageTag(),
                manifest.zoneId().getId(),
                snapshot.createdAt());
        ReportPublicWorkbookProjection workbookProjection = grant.link().allowedViewType() == ReportViewType.WORKBOOK
                ? new ReportPublicWorkbookProjection(
                        version.payload().title(),
                        version.payload().workbook(),
                        version.payload().resultSlots())
                : null;
        return new SharedReportSnapshotView(view, workbookProjection, payload.regionResults(), null);
    }

    private static void requirePageBounds(int pageNo, int pageSize) {
        if (pageSize < 1 || pageSize > 100 || pageNo < 1) {
            invalid();
        }
    }

    private record PublicSnapshotGrant(ReportShareLinkPort.ResolvedReportShareLink link,
                                       ReportResultSnapshot snapshot, ReportVersion version) {
    }

    private Optional<ReportShareLinkPort.ReportShareLinkView> findShareLink(
            SecurityContext context,
            Long snapshotId,
            Long shareLinkId
    ) {
        if (shareLinkId == null || shareLinkId <= 0) {
            throw notFound();
        }
        try {
            return links.findByResource(context, snapshotId.toString(), shareLinkId);
        } catch (IllegalArgumentException | IllegalStateException exception) {
            throw notFound();
        }
    }

    private ReportShareLinkPort.ResolvedReportShareLink resolveShareLink(String token) {
        try {
            return links.resolve(token);
        } catch (IllegalArgumentException | IllegalStateException exception) {
            throw notFound();
        }
    }

    private ReportResultSnapshot authorizeSnapshotView(SecurityContext context, Long snapshotId) {
        return authorizer.authorizeView(context, snapshotId).snapshot();
    }

    private void requireResolvedGrant(
            ReportShareLinkPort.ResolvedReportShareLink link,
            ReportResultSnapshot snapshot
    ) {
        if (link.expiresAt() == null
                || !link.expiresAt().isAfter(clock.instant())
                || !Objects.equals(link.appId(), snapshot.sourceAppId())
                || !Objects.equals(link.tenantId(), snapshot.tenantId())
                || !Objects.equals(link.reportDefinitionId(), snapshot.reportDefinitionId())
                || !Objects.equals(link.reportVersionId(), snapshot.reportVersionId())) {
            throw notFound();
        }
    }

    private ReportResultSnapshot snapshot(Long appId, Long tenantId, Long id) {
        return snapshots.findById(appId, tenantId, id).orElseThrow(this::notFound);
    }

    private ReportVersion publishedVersion(ReportResultSnapshot snapshot) {
        ReportVersion version = versions.findById(snapshot.sourceAppId(), snapshot.reportVersionId())
                .orElseThrow(this::notFound);
        if (version.status() != ReportVersionStatus.PUBLISHED) {
            throw notFound();
        }
        return version;
    }

    private static ReportRendererSnapshotView.ExternalPayload external(ReportSnapshotExternalPayload value) {
        return new ReportRendererSnapshotView.ExternalPayload(
                value.slotKey(),
                value.kind().name(),
                null,
                value.contentType(),
                value.rowCount(),
                value.byteSize(),
                value.checksumSha256());
    }

    private static Long parseSnapshotId(String value) {
        try {
            return Long.valueOf(value);
        } catch (RuntimeException exception) {
            throw new ReportingRuntimeException(ReportingErrorCode.NOT_FOUND, "REPORT_NOT_FOUND");
        }
    }

    private ReportingRuntimeException notFound() {
        return new ReportingRuntimeException(ReportingErrorCode.NOT_FOUND, "REPORT_NOT_FOUND");
    }

    private static void invalid() {
        throw new ReportingRuntimeException(ReportingErrorCode.INVALID_REQUEST, "REPORT_INVALID_REQUEST");
    }

    private static void expiryInvalid() {
        throw new ReportingRuntimeException(ReportingErrorCode.INVALID_REQUEST, "REPORT_SHARE_EXPIRY_INVALID");
    }

    private static void viewTypeMismatch() {
        throw new ReportingRuntimeException(ReportingErrorCode.INVALID_REQUEST, "REPORT_SHARE_VIEW_TYPE_MISMATCH");
    }

    private static ShareView shareView(
            ReportShareLinkPort.CreatedReportShareLink link,
            Long snapshotId
    ) {
        return new ShareView(
                link.shareLinkId(),
                snapshotId,
                link.shareCode(),
                link.status(),
                link.expiresAt(),
                link.allowedViewType(),
                link.allowExport(),
                link.versionNo(),
                link.token());
    }

    private static ShareView shareView(ReportShareLinkPort.ReportShareLinkView link) {
        return new ShareView(
                link.shareLinkId(),
                parseSnapshotId(link.resourceCode()),
                link.shareCode(),
                link.status(),
                link.expiresAt(),
                link.allowedViewType(),
                link.allowExport(),
                link.versionNo(),
                null);
    }

    public record ShareView(
            Long id,
            Long snapshotId,
            String shareCode,
            ReportSnapshotShareStatus status,
            Instant expiresAt,
            ReportViewType allowedViewType,
            boolean allowExport,
            Long versionNo,
            String token
    ) {
    }

    public record SharePage(List<ShareView> items, long total) {
    }

    public record SharedReportSnapshotView(
            ReportRendererSnapshotView snapshot,
            ReportPublicWorkbookProjection workbookProjection,
            Map<String, io.saasforge.reporting.domain.execution.ReportRepeatRegionResult> regionResults,
            String token
    ) {
        public ReportRendererSnapshotView manifest() {
            return snapshot;
        }
    }
}
