package io.saasforge.reporting.application.operations;

import io.saasforge.reporting.adapter.persistence.mybatis.ReportOperationsQueryMapper;
import io.saasforge.reporting.application.common.ReportAccessPolicy;
import io.saasforge.reporting.application.common.ReportingPermissionCodes;
import io.saasforge.reporting.application.port.ReportPlanCache;
import io.saasforge.reporting.application.port.ReportPlanCacheStats;
import io.saasforge.reporting.application.quota.ReportRuntimeQuotaDecision;
import io.saasforge.reporting.application.quota.ReportRuntimeQuotaPolicy;
import io.saasforge.security.SecurityContext;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

public final class ReportOperationsQueryService {

    private final ReportOperationsQueryMapper mapper;
    private final ReportPlanCache cache;
    private final ReportRuntimeQuotaPolicy quotaPolicy;
    private final ReportAccessPolicy accessPolicy;
    private final Clock clock;

    public ReportOperationsQueryService(
            ReportOperationsQueryMapper mapper,
            ReportPlanCache cache,
            ReportRuntimeQuotaPolicy quotaPolicy,
            ReportAccessPolicy accessPolicy,
            Clock clock
    ) {
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        this.cache = Objects.requireNonNull(cache, "cache");
        this.quotaPolicy = Objects.requireNonNull(quotaPolicy, "quotaPolicy");
        this.accessPolicy = Objects.requireNonNull(accessPolicy, "accessPolicy");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public ReportOperationsOverview overview(SecurityContext context) {
        accessPolicy.requireRuntime(context, ReportingPermissionCodes.OPERATION_READ);
        Long appId = context.appId();
        Long tenantId = context.tenantId();
        Instant since = clock.instant().minus(java.time.Duration.ofDays(1));
        ReportPlanCacheStats stats = cache.stats();
        return new ReportOperationsOverview(
                mapper.countActiveExecutions(appId, tenantId),
                mapper.countActiveExports(appId, tenantId),
                mapper.countRecentFailedExecutions(appId, tenantId, since),
                new ReportOperationsOverview.Cache(stats.hits(), stats.misses(), stats.puts(),
                        stats.invalidations(), stats.degraded(), stats.estimatedSize(), stats.hitRate()),
                mapper.storageSummary(appId, tenantId),
                mapper.recentFailures(appId, tenantId, 10)
        );
    }

    public List<ReportOperationsQuotaView> quotas(SecurityContext context) {
        accessPolicy.requireRuntime(context, ReportingPermissionCodes.OPERATION_READ);
        return List.of(
                quota(quotaPolicy.checkExecutionSubmission(context)),
                quota(quotaPolicy.checkExportSubmission(context)),
                quota(quotaPolicy.checkPreview(context))
        );
    }

    public ReportOperationsTrends trends(SecurityContext context) {
        accessPolicy.requireRuntime(context, ReportingPermissionCodes.OPERATION_READ);
        Instant since = clock.instant().minus(java.time.Duration.ofDays(1));
        return new ReportOperationsTrends(mapper.trends(context.appId(), context.tenantId(), since));
    }

    public ReleaseObservation releaseObservation(
            Long appId,
            String resourceKey,
            java.util.List<String> candidateVersions,
            long policyRevision,
            Instant fromInclusive,
            Instant toExclusive
    ) {
        positive(appId, "appId");
        if(resourceKey==null || resourceKey.isBlank() || candidateVersions==null || candidateVersions.isEmpty()) throw new IllegalArgumentException("REPORT_ROUTE_OBSERVATION_INVALID");
        if (policyRevision <= 0 || fromInclusive == null || toExclusive == null
                || !fromInclusive.isBefore(toExclusive)) {
            throw new IllegalArgumentException("REPORT_RELEASE_OBSERVATION_INVALID");
        }
        ReleaseObservation observation = mapper.releaseObservation(
                appId, resourceKey,candidateVersions,policyRevision, fromInclusive, toExclusive);
        return observation == null ? new ReleaseObservation(0, 0) : observation;
    }

    public VersionReference versionReference(Long appId, Long reportVersionId) {
        positive(appId, "appId");
        positive(reportVersionId, "reportVersionId");
        return mapper.versionReference(appId, reportVersionId);
    }

    public ReportOperationsOverview.Cache invalidateCache(
            SecurityContext context,
            InvalidateReportPlanCacheCommand command
    ) {
        accessPolicy.requireRuntime(context, ReportingPermissionCodes.OPERATION_WRITE);
        Long versionId = command == null ? null : command.reportVersionId();
        if (versionId == null) {
            cache.invalidateAll(context.appId());
        } else {
            if (versionId <= 0) {
                throw new io.saasforge.reporting.application.common.ReportingRuntimeException(
                        io.saasforge.reporting.application.common.ReportingErrorCode.INVALID_REQUEST,
                        "REPORT_INVALID_REQUEST");
            }
            cache.invalidate(context.appId(), versionId);
        }
        ReportPlanCacheStats stats = cache.stats();
        return new ReportOperationsOverview.Cache(stats.hits(), stats.misses(), stats.puts(),
                stats.invalidations(), stats.degraded(), stats.estimatedSize(), stats.hitRate());
    }

    private static ReportOperationsQuotaView quota(ReportRuntimeQuotaDecision decision) {
        return new ReportOperationsQuotaView(decision.operation(), decision.scope(), decision.limit(),
                decision.current(), decision.allowed(), decision.reasonCode());
    }

    private static Long positive(Long value, String field) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(field + " must be positive");
        }
        return value;
    }

    public record ReleaseObservation(long sampleCount, long failureCount) {
        public ReleaseObservation {
            if (sampleCount < 0 || failureCount < 0 || failureCount > sampleCount) {
                throw new IllegalArgumentException("invalid report release observation");
            }
        }
    }

    public record VersionReference(String referenceType, long referenceCount) {
        public VersionReference {
            if (referenceType == null || referenceType.isBlank() || referenceCount <= 0) {
                throw new IllegalArgumentException("invalid report version reference");
            }
        }
    }
}
