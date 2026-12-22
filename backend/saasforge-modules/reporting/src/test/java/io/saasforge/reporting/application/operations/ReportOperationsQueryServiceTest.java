package io.saasforge.reporting.application.operations;

import io.saasforge.reporting.adapter.persistence.mybatis.ReportOperationsQueryMapper;
import io.saasforge.reporting.application.common.ReportAccessPolicy;
import io.saasforge.reporting.application.common.ReportingPermissionCodes;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.application.port.ReportPlanCache;
import io.saasforge.reporting.application.port.ReportPlanCacheKey;
import io.saasforge.reporting.application.port.ReportPlanCacheStats;
import io.saasforge.reporting.application.quota.ReportRuntimeOperation;
import io.saasforge.reporting.application.quota.ReportRuntimeQuotaPolicy;
import io.saasforge.reporting.application.quota.ReportRuntimeQuotaProbe;
import io.saasforge.reporting.application.quota.ReportRuntimeQuotaScope;
import io.saasforge.reporting.config.ReportingProperties;
import io.saasforge.reporting.domain.plan.CompiledReportPlan;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReportOperationsQueryServiceTest {

    private final ReportOperationsQueryMapper mapper = mock(ReportOperationsQueryMapper.class);
    private final RecordingCache cache = new RecordingCache();
    private final ReportingProperties properties = new ReportingProperties();
    private final RecordingProbe probe = new RecordingProbe();
    private final Clock clock = Clock.fixed(Instant.parse("2026-08-23T10:00:00Z"), ZoneOffset.UTC);
    private final ReportRuntimeQuotaPolicy quotaPolicy = new ReportRuntimeQuotaPolicy(properties, probe, clock);
    private final ReportOperationsQueryService service = new ReportOperationsQueryService(
            mapper, cache, quotaPolicy, new ReportAccessPolicy(), clock);

    @Test
    void overviewUsesCurrentAppTenantAndCombinesCacheStorageAndFailures() {
        when(mapper.countActiveExecutions(1L, 10L)).thenReturn(2L);
        when(mapper.countActiveExports(1L, 10L)).thenReturn(1L);
        when(mapper.countRecentFailedExecutions(1L, 10L, Instant.parse("2026-08-22T10:00:00Z")))
                .thenReturn(3L);
        when(mapper.storageSummary(1L, 10L)).thenReturn(List.of(
                new ReportOperationsOverview.Storage("FILE", 4, 1_024, 512)));
        when(mapper.recentFailures(1L, 10L, 10)).thenReturn(List.of(
                new ReportOperationsOverview.Failure(501L, 100L, "monthly-sales", "月度销售报表",
                        200L, 2, "PUBLISHED", "REPORT_FAILED",
                        Instant.parse("2026-08-23T09:00:00Z"), Instant.parse("2026-08-23T09:01:00Z"))));
        cache.stats = new ReportPlanCacheStats(8, 2, 4, 1, 0, 12);

        ReportOperationsOverview overview = service.overview(context(ReportingPermissionCodes.OPERATION_READ));

        assertThat(overview.activeExecutions()).isEqualTo(2);
        assertThat(overview.activeExports()).isEqualTo(1);
        assertThat(overview.recentFailures()).isEqualTo(3);
        assertThat(overview.cache().hitRate()).isEqualTo(0.8d);
        assertThat(overview.storage()).singleElement()
                .extracting(ReportOperationsOverview.Storage::storageType).isEqualTo("FILE");
        assertThat(overview.failures()).singleElement()
                .extracting(ReportOperationsOverview.Failure::executionId).isEqualTo(501L);
    }

    @Test
    void quotasExposePolicyDecisionsForExecutionExportAndPreview() {
        properties.getRuntime().setMaximumConcurrentExecutionsPerTenant(1);
        probe.activeExecutions = 1;

        List<ReportOperationsQuotaView> quotas = service.quotas(context(ReportingPermissionCodes.OPERATION_READ));

        assertThat(quotas).extracting(ReportOperationsQuotaView::operation)
                .containsExactly(ReportRuntimeOperation.EXECUTION,
                        ReportRuntimeOperation.EXPORT, ReportRuntimeOperation.PREVIEW);
        assertThat(quotas.getFirst().scope()).isEqualTo(ReportRuntimeQuotaScope.TENANT);
        assertThat(quotas.getFirst().allowed()).isFalse();
        assertThat(quotas.getFirst().reasonCode()).isEqualTo("REPORT_ACTIVE_EXECUTION_LIMIT_EXCEEDED");
    }

    @Test
    void trendsUsesTwentyFourHourWindowFromCurrentContext() {
        List<ReportOperationsTrends.Bucket> buckets = List.of(
                new ReportOperationsTrends.Bucket(Instant.parse("2026-08-23T09:00:00Z"), 4, 1, 2, 3, 512));
        when(mapper.trends(1L, 10L, Instant.parse("2026-08-22T10:00:00Z"))).thenReturn(buckets);

        ReportOperationsTrends trends = service.trends(context(ReportingPermissionCodes.OPERATION_READ));

        assertThat(trends.buckets()).isEqualTo(buckets);
        verify(mapper).trends(1L, 10L, Instant.parse("2026-08-22T10:00:00Z"));
    }

    @Test
    void invalidateRequiresWritePermissionAndTargetsOnlyCurrentApp() {
        ReportOperationsOverview.Cache result = service.invalidateCache(
                context(ReportingPermissionCodes.OPERATION_WRITE),
                new InvalidateReportPlanCacheCommand(200L));

        assertThat(cache.invalidatedAppId).isEqualTo(1L);
        assertThat(cache.invalidatedVersionId).isEqualTo(200L);
        assertThat(result.invalidations()).isEqualTo(1);
        assertThatThrownBy(() -> service.invalidateCache(
                context(ReportingPermissionCodes.OPERATION_READ),
                new InvalidateReportPlanCacheCommand(200L)))
                .isInstanceOf(ReportingRuntimeException.class);
    }

    @Test
    void invalidateRejectsNonPositiveVersionIdBeforeCallingCache() {
        assertThatThrownBy(() -> service.invalidateCache(
                context(ReportingPermissionCodes.OPERATION_WRITE),
                new InvalidateReportPlanCacheCommand(0L)))
                .isInstanceOf(ReportingRuntimeException.class)
                .hasMessageContaining("REPORT_INVALID_REQUEST");

        assertThat(cache.invalidatedVersionId).isNull();
    }

    private static SecurityContext context(String permission) {
        return new SecurityContext(
                new TenantContext(10L, "tenant-10", "ADMIN", "Tenant 10", 1),
                new AppContext(1L, "platform", "Platform Console", 1),
                Set.of(10L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 17L, "User 17", "INTERNAL"),
                Set.of("REPORT_ADMIN"),
                Set.of(permission),
                List.of(), null, Set.of(), Set.of(), "trace", AuthenticationMethod.BEARER, 99L);
    }

    private static final class RecordingCache implements ReportPlanCache {
        private ReportPlanCacheStats stats = new ReportPlanCacheStats(0, 0, 0, 0, 0, 0);
        private Long invalidatedAppId;
        private Long invalidatedVersionId;

        @Override
        public Optional<CompiledReportPlan> get(ReportPlanCacheKey cacheKey) {
            return Optional.empty();
        }

        @Override
        public void put(ReportPlanCacheKey cacheKey, CompiledReportPlan plan) {
        }

        @Override
        public void invalidate(Long appId, Long reportVersionId) {
            invalidatedAppId = appId;
            invalidatedVersionId = reportVersionId;
            stats = new ReportPlanCacheStats(stats.hits(), stats.misses(), stats.puts(),
                    stats.invalidations() + 1, stats.degraded(), stats.estimatedSize());
        }

        @Override
        public void invalidateAll(Long appId) {
            invalidatedAppId = appId;
            invalidatedVersionId = null;
            stats = new ReportPlanCacheStats(stats.hits(), stats.misses(), stats.puts(),
                    stats.invalidations() + 1, stats.degraded(), stats.estimatedSize());
        }

        @Override
        public ReportPlanCacheStats stats() {
            return stats;
        }
    }

    private static final class RecordingProbe implements ReportRuntimeQuotaProbe {
        private long activeExecutions;

        @Override
        public long countActiveExecutions(Long sourceAppId, Long tenantId) {
            return activeExecutions;
        }

        @Override
        public long countActiveExports(Long sourceAppId, Long tenantId) {
            return 0;
        }

        @Override
        public long countExecutionSubmissionsSince(Long sourceAppId, Long tenantId, Instant since) {
            return 0;
        }

        @Override
        public long countExportSubmissionsSince(Long sourceAppId, Long tenantId, Instant since) {
            return 0;
        }
    }
}
