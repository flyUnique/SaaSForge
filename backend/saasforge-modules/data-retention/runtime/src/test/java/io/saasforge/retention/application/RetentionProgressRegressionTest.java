package io.saasforge.retention.application;

import io.saasforge.retention.adapter.metrics.DataRetentionMetrics;
import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCandidate;
import io.saasforge.retention.core.RetentionCandidateBatch;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionCursor;
import io.saasforge.retention.core.RetentionMutationResult;
import io.saasforge.retention.core.RetentionPolicyView;
import io.saasforge.retention.core.RetentionRunRequest;
import io.saasforge.retention.core.RetentionTenantPage;
import io.saasforge.retention.port.RetentionCleanupContributor;
import io.saasforge.retention.support.InMemoryRetentionInfrastructure;
import io.saasforge.security.ExecutionScope;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RetentionProgressRegressionTest {
    private static final Instant NOW = Instant.parse("2026-10-16T00:00:00Z");
    private final InMemoryRetentionInfrastructure infrastructure = new InMemoryRetentionInfrastructure();
    private final List<Long> examined = new ArrayList<>();
    private final List<Long> applied = new ArrayList<>();
    private boolean fail;

    @Test
    void restartContinuesAfterHeldPrefixAndCompletesLaterTenantsBeforeResettingRound() {
        var first = coordinator();
        assertThat(first.run(request(false), ExecutionScope.APP, 1L, 99L).heldCount()).isEqualTo(2);
        // New process, same durable checkpoint service. Completed earlier tenants consume no candidate budget.
        var second = coordinator();
        assertThat(second.run(request(false), ExecutionScope.APP, 1L, 99L).deletedCount()).isEqualTo(2);
        assertThat(applied).containsExactly(103L, 203L);
        assertThat(examined).containsExactly(101L, 102L, 103L, 201L, 202L, 203L);
        // A new scheduled job starts a fresh full scan and can reconsider released holds.
        assertThat(second.run(request(false), ExecutionScope.APP, 1L, 101L).heldCount()).isEqualTo(2);
        assertThat(examined.subList(6, 8)).containsExactly(101L, 102L);
    }

    @Test
    void simulationDoesNotReadOrAdvanceRealCheckpoint() {
        coordinator().run(request(false), ExecutionScope.APP, 1L, 99L);
        assertThat(coordinator().run(request(true), ExecutionScope.APP, 1L, 100L).heldCount()).isEqualTo(2);
        assertThat(coordinator().run(request(false), ExecutionScope.APP, 1L, 99L).deletedCount()).isEqualTo(2);
        assertThat(applied).containsExactly(103L, 203L);
    }

    @Test
    void failedMutationRetriesTheSameBatchRatherThanSkippingIt() {
        coordinator().run(request(false), ExecutionScope.APP, 1L, 99L);
        fail = true;
        assertThat(coordinator().run(request(false), ExecutionScope.APP, 1L, 99L).failedTargetCount()).isEqualTo(1);
        fail = false;
        assertThat(coordinator().run(request(false), ExecutionScope.APP, 1L, 99L).deletedCount()).isEqualTo(2);
        assertThat(applied).containsExactly(103L, 203L);
        assertThat(examined).containsSubsequence(203L, 203L);
    }

    private RetentionRunRequest request(boolean dryRun) { return new RetentionRunRequest(dryRun, Set.of("resource")); }

    private RetentionCleanupCoordinator coordinator() {
        var properties = new DataRetentionProperties();
        properties.setBatchSize(1);
        properties.setMaxRowsPerRun(3);
        var contributor = new RetentionCleanupContributor() {
            public String targetCode() { return "stage"; }
            public String resourceTargetCode() { return "resource"; }
            public int order() { return 1; }
            public io.saasforge.retention.core.RetentionResourceScope resourceScope() {
                return io.saasforge.retention.core.RetentionResourceScope.APP;
            }
            public RetentionPolicyView policy() {
                return new RetentionPolicyView(targetCode(), 1, RetentionAction.DELETE, Duration.ZERO, Duration.ZERO, true);
            }
            public RetentionCandidateBatch findCandidates(RetentionCleanupContext context, RetentionCursor cursor, int limit) {
                long start = cursor == null ? context.tenantId() * 100 + 1 : cursor.resourceId() + 1;
                long end = context.tenantId() * 100 + 3;
                if (start > end) { return RetentionCandidateBatch.empty(); }
                examined.add(start);
                return new RetentionCandidateBatch(List.of(new RetentionCandidate(start, RetentionAction.DELETE, NOW)),
                        new RetentionCursor(NOW, start), start < end);
            }
            public RetentionMutationResult apply(RetentionCleanupContext context, RetentionAction action, List<Long> ids) {
                if (fail) { throw new IllegalStateException("synthetic failure"); }
                applied.addAll(ids);
                return RetentionMutationResult.deleted(ids.size());
            }
        };
        PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
        when(transactions.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        return new RetentionCleanupCoordinator(new RetentionPolicyRegistry(List.of(contributor), properties),
                (after, limit) -> new RetentionTenantPage(List.of(1L, 2L).stream().filter(id -> after == null || id > after).toList(), null, false), tenant -> List.of(1L),
                (context, target, ids, now) -> ids.stream().filter(id -> id % 100 < 3).collect(java.util.stream.Collectors.toSet()),
                List.of(), properties, Clock.fixed(NOW, ZoneOffset.UTC), transactions,
                DataRetentionMetrics.noop(), infrastructure, infrastructure);
    }
}
