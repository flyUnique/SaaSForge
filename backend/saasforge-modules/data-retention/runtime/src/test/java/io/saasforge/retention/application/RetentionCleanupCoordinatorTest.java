package io.saasforge.retention.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.saasforge.retention.adapter.metrics.DataRetentionMetrics;
import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCandidate;
import io.saasforge.retention.core.RetentionCandidateBatch;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionCursor;
import io.saasforge.retention.core.RetentionMutationResult;
import io.saasforge.retention.core.RetentionPolicyView;
import io.saasforge.retention.core.RetentionRunRequest;
import io.saasforge.retention.core.RetentionRunSummary;
import io.saasforge.retention.core.RetentionTenantPage;
import io.saasforge.retention.port.RetentionCleanupContributor;
import io.saasforge.retention.port.RetentionHoldLookup;
import io.saasforge.retention.port.RetentionTenantProvider;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

class RetentionCleanupCoordinatorTest {

    private static final Instant NOW = Instant.parse("2026-01-02T03:04:05Z");

    @Test
    void dryRunCountsCandidatesWithoutMutationAndHonorsHolds() {
        RecordingContributor contributor = contributor("messaging-outbox", List.of(1L, 2L, 3L));
        RetentionHoldLookup holds = (context, target, ids, now) -> Set.of(2L);
        RetentionCleanupCoordinator coordinator = coordinator(List.of(contributor), holds);

        RetentionRunSummary summary = coordinator.run(new RetentionRunRequest(true, Set.of()), io.saasforge.security.ExecutionScope.PLATFORM, null, 99L);

        assertThat(summary.tenantCount()).isEqualTo(1);
        assertThat(summary.candidateCount()).isEqualTo(3);
        assertThat(summary.heldCount()).isEqualTo(1);
        assertThat(summary.deletedCount()).isZero();
        assertThat(contributor.appliedIds).isEmpty();
    }

    @Test
    void platformRunShardsAppResourcesAndScansTenantResourcesOnce() {
        RecordingContributor appContributor = contributor("app-target", List.of(10L));
        appContributor.scope = io.saasforge.retention.core.RetentionResourceScope.APP;
        RecordingContributor tenantContributor = contributor("tenant-target", List.of(30L));
        RetentionCleanupCoordinator coordinator = coordinator(List.of(appContributor, tenantContributor),
                (context, target, ids, now) -> Long.valueOf(2L).equals(context.sourceAppId()) ? ids : Set.of());

        RetentionRunSummary summary = coordinator.run(new RetentionRunRequest(false, Set.of()),
                io.saasforge.security.ExecutionScope.PLATFORM, null, 99L);

        assertThat(appContributor.contexts).extracting(RetentionCleanupContext::sourceAppId).containsExactly(1L, 2L);
        assertThat(appContributor.appliedIds).containsExactly(11L);
        assertThat(appContributor.contexts).extracting(RetentionCleanupContext::currentJobId).containsOnly(99L);
        assertThat(tenantContributor.contexts).hasSize(1);
        assertThat(tenantContributor.contexts.getFirst().sourceAppId()).isNull();
        assertThat(summary.candidateCount()).isEqualTo(3);
        assertThat(summary.heldCount()).isEqualTo(1);
        assertThat(summary.deletedCount()).isEqualTo(2);
    }

    @Test
    void usesRequiresNewForBatchAndFiltersReferenceBlockedIds() {
        RecordingContributor contributor = contributor("async-job-success", List.of(10L, 11L));
        PlatformTransactionManager transactions = transactionManager();
        RetentionCleanupCoordinator coordinator = coordinator(
                List.of(contributor),
                (context, target, ids, now) -> Set.of(),
                transactions,
                List.of(new TestReferenceGuard("async-job-success", Set.of(11L)))
        );

        RetentionRunSummary summary = coordinator.run(new RetentionRunRequest(false, Set.of()), io.saasforge.security.ExecutionScope.PLATFORM, null, 99L);

        assertThat(contributor.appliedIds).containsExactly(10L);
        assertThat(summary.deletedCount()).isEqualTo(1);
        assertThat(summary.blockedCount()).isEqualTo(1);
        verify(transactions, times(3)).getTransaction(any(TransactionDefinition.class));
        org.mockito.ArgumentCaptor<TransactionDefinition> definition =
                org.mockito.ArgumentCaptor.forClass(TransactionDefinition.class);
        verify(transactions, times(3)).getTransaction(definition.capture());
        assertThat(definition.getAllValues().getFirst().getPropagationBehavior())
                .isEqualTo(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Test
    void continuesAfterTargetFailureAndMarksOnlyStableErrorCode() {
        RecordingContributor failing = contributor("audit-log-security", List.of(7L));
        failing.failure = new IllegalStateException("database detail must stay private");
        RecordingContributor succeeding = contributor("messaging-outbox", List.of(9L));
        RetentionCleanupCoordinator coordinator = coordinator(
                List.of(failing, succeeding),
                (context, target, ids, now) -> Set.of()
        );

        RetentionRunSummary summary = coordinator.run(new RetentionRunRequest(false, Set.of()), io.saasforge.security.ExecutionScope.PLATFORM, null, 99L);

        assertThat(summary.failedTargetCount()).isEqualTo(1);
        assertThat(summary.targets().get("audit-log-security").errorCode())
                .isEqualTo("DATA_RETENTION_TARGET_FAILED");
        assertThat(summary.targets().toString()).doesNotContain("database detail must stay private");
        assertThat(succeeding.appliedIds).containsExactly(9L);
    }

    @Test
    void stopsAtRowBudgetAndUsesOneIndependentTransactionPerBatch() {
        PagedContributor contributor = new PagedContributor(List.of(21L, 22L, 23L));
        DataRetentionProperties properties = new DataRetentionProperties();
        properties.setBatchSize(1);
        properties.setMaxRowsPerRun(2);
        PlatformTransactionManager transactions = transactionManager();
        RetentionCleanupCoordinator coordinator = coordinator(
                List.of(contributor),
                (context, target, ids, now) -> Set.of(),
                transactions,
                List.of(),
                properties
        );

        RetentionRunSummary summary = coordinator.run(new RetentionRunRequest(false, Set.of()), io.saasforge.security.ExecutionScope.PLATFORM, null, 99L);

        assertThat(summary.candidateCount()).isEqualTo(2);
        assertThat(summary.deletedCount()).isEqualTo(2);
        assertThat(summary.truncated()).isTrue();
        assertThat(contributor.appliedIds).containsExactly(21L, 22L);
        verify(transactions, times(2)).getTransaction(any(TransactionDefinition.class));
        verify(transactions, times(2)).commit(any(TransactionStatus.class));
    }

    private static RetentionCleanupCoordinator coordinator(
            List<RetentionCleanupContributor> contributors,
            RetentionHoldLookup holds
    ) {
        return coordinator(contributors, holds, transactionManager(), List.of());
    }

    private static RetentionCleanupCoordinator coordinator(
            List<RetentionCleanupContributor> contributors,
            RetentionHoldLookup holds,
            PlatformTransactionManager transactions,
            List<io.saasforge.retention.port.RetentionReferenceGuard> guards
    ) {
        DataRetentionProperties properties = new DataRetentionProperties();
        return coordinator(contributors, holds, transactions, guards, properties);
    }

    private static RetentionCleanupCoordinator coordinator(
            List<RetentionCleanupContributor> contributors,
            RetentionHoldLookup holds,
            PlatformTransactionManager transactions,
            List<io.saasforge.retention.port.RetentionReferenceGuard> guards,
            DataRetentionProperties properties
    ) {
        RetentionTenantProvider tenants = (afterTenantId, limit) -> afterTenantId == null
                ? new RetentionTenantPage(List.of(101L), null, false)
                : new RetentionTenantPage(List.of(), null, false);
        return new RetentionCleanupCoordinator(
                new RetentionPolicyRegistry(contributors, properties),
                tenants,
                tenantId -> List.of(1L, 2L),
                holds,
                guards,
                properties,
                Clock.fixed(NOW, ZoneOffset.UTC),
                transactions,
                DataRetentionMetrics.noop(),
                new io.saasforge.retention.support.InMemoryRetentionInfrastructure(NOW),
                new io.saasforge.retention.support.InMemoryRetentionInfrastructure(NOW)
        );
    }

    @Test
    void completesItsSummaryAndMetricsWithoutAnAuditDependency() {
        var contributor = contributor("native-cleanup", List.of(10L));
        contributor.scope = io.saasforge.retention.core.RetentionResourceScope.APP;
        var properties = new DataRetentionProperties();
        var meters = new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
        try {
            var coordinator = new RetentionCleanupCoordinator(new RetentionPolicyRegistry(List.of(contributor), properties),
                    (after, limit) -> new RetentionTenantPage(List.of(101L), null, false), tenant -> List.of(1L, 2L),
                    (context, target, ids, now) -> Set.of(), List.of(), properties, Clock.fixed(NOW, ZoneOffset.UTC),
                    transactionManager(), new io.saasforge.retention.adapter.metrics.MicrometerDataRetentionMetrics(meters),
                    new io.saasforge.retention.support.InMemoryRetentionInfrastructure(NOW),
                    new io.saasforge.retention.support.InMemoryRetentionInfrastructure(NOW));
            var summary = coordinator.run(new RetentionRunRequest(false, Set.of()),
                    io.saasforge.security.ExecutionScope.PLATFORM, null, 99L);
            assertThat(summary.deletedCount()).isEqualTo(2);
            assertThat(summary.failedTargetCount()).isZero();
            assertThat(contributor.contexts).extracting(RetentionCleanupContext::sourceAppId).containsExactly(1L, 2L);
            assertThat(contributor.contexts).extracting(RetentionCleanupContext::currentJobId).containsOnly(99L);
            assertThat(meters.get("saasforge.data.retention.rows").tags("target", "native-cleanup", "outcome", "applied").counter().count()).isEqualTo(2);
            assertThat(meters.get("saasforge.data.retention.runs").tags("outcome", "success", "dry_run", "false").counter().count()).isEqualTo(1);
        } finally {
            meters.close();
        }
    }

    private static PlatformTransactionManager transactionManager() {
        PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
        when(manager.getTransaction(any(TransactionDefinition.class))).thenReturn(mock(TransactionStatus.class));
        return manager;
    }

    private static RecordingContributor contributor(String targetCode, List<Long> ids) {
        return new RecordingContributor(targetCode, ids);
    }

    private static final class RecordingContributor implements RetentionCleanupContributor {

        private final String targetCode;
        private final List<Long> ids;
        private final List<Long> appliedIds = new ArrayList<>();
        private RuntimeException failure;
        private io.saasforge.retention.core.RetentionResourceScope scope = io.saasforge.retention.core.RetentionResourceScope.TENANT;
        private final List<RetentionCleanupContext> contexts = new ArrayList<>();

        @Override
        public io.saasforge.retention.core.RetentionResourceScope resourceScope() {
            return scope;
        }

        private RecordingContributor(String targetCode, List<Long> ids) {
            this.targetCode = targetCode;
            this.ids = ids;
        }

        @Override
        public String targetCode() {
            return targetCode;
        }

        @Override
        public int order() {
            return targetCode.startsWith("audit") ? 10 : 20;
        }

        @Override
        public RetentionPolicyView policy() {
            return new RetentionPolicyView(
                    targetCode,
                    order(),
                    RetentionAction.DELETE,
                    Duration.ofDays(30),
                    Duration.ofDays(30),
                    false
            );
        }

        @Override
        public RetentionCandidateBatch findCandidates(
                RetentionCleanupContext context,
                RetentionCursor cursor,
                int limit
        ) {
            contexts.add(context);
            if (failure != null) {
                throw failure;
            }
            return new RetentionCandidateBatch(
                    ids.stream().map(id -> new RetentionCandidate(scope == io.saasforge.retention.core.RetentionResourceScope.APP
                            ? id + context.sourceAppId() : id, RetentionAction.DELETE, context.cutoff())).toList(),
                    null,
                    false
            );
        }

        @Override
        public RetentionMutationResult apply(
                RetentionCleanupContext context,
                RetentionAction action,
                List<Long> resourceIds
        ) {
            appliedIds.addAll(resourceIds);
            return RetentionMutationResult.deleted(resourceIds.size());
        }
    }

    private record TestReferenceGuard(String targetCode, Set<Long> blockedIds)
            implements io.saasforge.retention.port.RetentionReferenceGuard {

        @Override
        public Set<Long> blockedResourceIds(Long tenantId, Set<Long> resourceIds, Instant now) {
            return blockedIds;
        }
    }

    private static final class PagedContributor implements RetentionCleanupContributor {

        private final List<Long> ids;
        private final List<Long> appliedIds = new ArrayList<>();

        private PagedContributor(List<Long> ids) {
            this.ids = ids;
        }

        @Override
        public String targetCode() {
            return "paged-target";
        }

        @Override
        public int order() {
            return 1;
        }

        @Override
        public RetentionPolicyView policy() {
            return new RetentionPolicyView(
                    targetCode(),
                    order(),
                    RetentionAction.DELETE,
                    Duration.ofDays(30),
                    Duration.ofDays(30),
                    false
            );
        }

        @Override
        public RetentionCandidateBatch findCandidates(
                RetentionCleanupContext context,
                RetentionCursor cursor,
                int limit
        ) {
            int start = cursor == null ? 0 : ids.indexOf(cursor.resourceId()) + 1;
            int end = Math.min(start + limit, ids.size());
            List<RetentionCandidate> candidates = ids.subList(start, end).stream()
                    .map(id -> new RetentionCandidate(id, RetentionAction.DELETE, context.cutoff()))
                    .toList();
            boolean hasMore = end < ids.size();
            RetentionCursor next = candidates.isEmpty()
                    ? null
                    : new RetentionCursor(context.cutoff(), candidates.getLast().resourceId());
            return new RetentionCandidateBatch(candidates, next, hasMore);
        }

        @Override
        public RetentionMutationResult apply(
                RetentionCleanupContext context,
                RetentionAction action,
                List<Long> resourceIds
        ) {
            appliedIds.addAll(resourceIds);
            return RetentionMutationResult.deleted(resourceIds.size());
        }
    }
}
