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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ResourceRetentionRegressionTest {
    private static final Instant NOW = Instant.parse("2026-10-16T00:00:00Z");

    @Test
    void recordDeadlineIsComparedToNowWithoutAnAdditionalAge() {
        Stage stage = new Stage("payload", "resource", true);
        coordinator(List.of(stage), (context, target, ids, now) -> Set.of()).run(
                new RetentionRunRequest(false, Set.of()), ExecutionScope.PLATFORM, null, 99L);
        assertThat(stage.contexts.getFirst().cutoff()).isEqualTo(NOW);
    }

    @Test
    void resourceSelectionIncludesEveryInternalStageAndRejectsStageSelection() {
        Stage payload = new Stage("payload", "resource", false);
        Stage history = new Stage("history", "resource", false);
        RetentionPolicyRegistry registry = new RetentionPolicyRegistry(List.of(payload, history), new DataRetentionProperties());
        assertThat(registry.selected(Set.of("resource"))).containsExactlyInAnyOrder(payload, history);
        assertThat(registry.targets()).extracting(io.saasforge.retention.core.RetentionTargetView::targetCode)
                .containsExactly("resource");
        assertThat(registry.target("resource").stages()).extracting(RetentionPolicyView::targetCode)
                .containsExactly("history", "payload");
        assertThatThrownBy(() -> registry.selected(Set.of("payload"))).isInstanceOf(DataRetentionException.class);
    }

    @Test
    void oneResourceCannotMixTenantAndAppStages() {
        Stage tenantStage = new Stage("tenant-stage", "resource", false);
        Stage appStage = new Stage("app-stage", "resource", false) {
            public io.saasforge.retention.core.RetentionResourceScope resourceScope() {
                return io.saasforge.retention.core.RetentionResourceScope.APP;
            }
        };
        assertThatThrownBy(() -> new RetentionPolicyRegistry(List.of(tenantStage, appStage), new DataRetentionProperties()))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("same resource scope");
    }

    @Test
    void fixedSecretDeadlinesCannotBeExtendedByResourceHolds() {
        Stage secrets=new Stage("secret-material","secret-material",true) {
            public boolean supportsHolds() {return false;}
        };
        var registry=new RetentionPolicyRegistry(List.of(secrets),new DataRetentionProperties());
        assertThat(registry.target("secret-material").holdsSupported()).isFalse();
        var result=coordinator(List.of(secrets),(context,target,ids,now)->ids).run(
                new RetentionRunRequest(false,Set.of()),ExecutionScope.PLATFORM,null,99L);
        assertThat(secrets.applied).containsExactly(1L);
        assertThat(result.heldCount()).isZero();
    }

    @Test
    void oneResourceHoldProtectsAllStagesAndSummaryUsesResourceCode() {
        Stage payload = new Stage("payload", "resource", false);
        Stage history = new Stage("history", "resource", false);
        var result = coordinator(List.of(payload, history), (context, target, ids, now) ->
                target.equals("resource") ? ids : Set.of()).run(
                new RetentionRunRequest(false, Set.of()), ExecutionScope.PLATFORM, null, 99L);
        assertThat(payload.applied).isEmpty();
        assertThat(history.applied).isEmpty();
        assertThat(result.targets()).containsOnlyKeys("resource");
        assertThat(result.heldCount()).isEqualTo(2);
    }

    @Test
    void failingResourceDoesNotFreezeCompletedUnrelatedResourcesForever() {
        Stage healthy = new Stage("healthy-stage", "healthy", false);
        Stage failing = new Stage("failing-stage", "failing", false) {
            public RetentionMutationResult apply(RetentionCleanupContext context, RetentionAction action, List<Long> ids) {
                throw new IllegalStateException("synthetic persistent resource failure");
            }
        };
        var coordinator = coordinator(List.of(healthy, failing), (context, target, ids, now) -> Set.of());
        coordinator.run(new RetentionRunRequest(false, Set.of()), ExecutionScope.PLATFORM, null, 99L);
        coordinator.run(new RetentionRunRequest(false, Set.of()), ExecutionScope.PLATFORM, null, 100L);
        assertThat(healthy.applied).containsExactly(1L, 1L);
    }

    @Test
    void largeConfiguredBudgetYieldsBeforeTheCurrentJobsLeaseExpires() {
        var current = new java.util.concurrent.atomic.AtomicReference<>(NOW);
        Clock movingClock = new Clock() {
            public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
            public Clock withZone(java.time.ZoneId zone) { return this; }
            public Instant instant() { return current.get(); }
        };
        Stage stage = new Stage("payload", "resource", true) {
            public RetentionCandidateBatch findCandidates(RetentionCleanupContext context, RetentionCursor cursor, int limit) {
                current.updateAndGet(value -> value.plusSeconds(2));
                long id = cursor == null ? 1L : 2L;
                return new RetentionCandidateBatch(List.of(new RetentionCandidate(id, RetentionAction.DELETE, NOW)),
                        new RetentionCursor(NOW, id), id == 1L);
            }
        };
        var settings = new DataRetentionProperties();
        settings.setMaxRuntime(Duration.ofHours(12));
        PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
        when(transactions.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        var infrastructure = new io.saasforge.retention.support.InMemoryRetentionInfrastructure(NOW);
        var coordinator = new RetentionCleanupCoordinator(new RetentionPolicyRegistry(List.of(stage), settings),
                (after, limit) -> new RetentionTenantPage(List.of(101L).stream().filter(id -> after == null || id > after).toList(), null, false),
                tenant -> List.of(), (context, target, ids, now) -> Set.of(), List.of(), settings, movingClock, transactions,
                DataRetentionMetrics.noop(), infrastructure, infrastructure);
        var claimed = mock(io.saasforge.asynctask.core.AsyncJob.class);
        when(claimed.executionScope()).thenReturn(ExecutionScope.PLATFORM);
        when(claimed.tenantId()).thenReturn(1L);

        when(claimed.sourceAppId()).thenReturn(null);
        when(claimed.jobId()).thenReturn(99L);
        when(claimed.attempts()).thenReturn(1);
        when(claimed.createdAt()).thenReturn(NOW);
        when(claimed.timeoutAt()).thenReturn(NOW.plusSeconds(3));
        var summary = coordinator.run(new RetentionRunRequest(false, Set.of()), claimed);
        assertThat(stage.applied).containsExactly(1L);
        assertThat(summary.truncated()).isTrue();
        assertThat(summary.failedTargetCount()).isZero();
    }

    private static RetentionCleanupCoordinator coordinator(List<RetentionCleanupContributor> stages,
            io.saasforge.retention.port.RetentionHoldLookup holds) {
        PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
        when(transactions.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        var properties = new DataRetentionProperties();
        return new RetentionCleanupCoordinator(new RetentionPolicyRegistry(stages, properties),
                (after, limit) -> new RetentionTenantPage(List.of(101L), null, false), tenant -> List.of(1L, 2L),
                holds, List.of(), properties, Clock.fixed(NOW, ZoneOffset.UTC), transactions, DataRetentionMetrics.noop(),
                new io.saasforge.retention.support.InMemoryRetentionInfrastructure(),
                new io.saasforge.retention.support.InMemoryRetentionInfrastructure());
    }

    static class Stage implements RetentionCleanupContributor {
        final String stage;
        final String resource;
        final boolean deadline;
        final List<RetentionCleanupContext> contexts = new ArrayList<>();
        final List<Long> applied = new ArrayList<>();
        Stage(String stage, String resource, boolean deadline) {
            this.stage = stage; this.resource = resource; this.deadline = deadline;
        }
        public String targetCode() { return stage; }
        public String resourceTargetCode() { return resource; }
        public int order() { return 1; }
        public RetentionPolicyView policy() {
            return new RetentionPolicyView(stage, 1, RetentionAction.DELETE, Duration.ofDays(30), Duration.ZERO, deadline);
        }
        public RetentionCandidateBatch findCandidates(RetentionCleanupContext context, RetentionCursor cursor, int limit) {
            contexts.add(context);
            return new RetentionCandidateBatch(List.of(new RetentionCandidate(1L, RetentionAction.DELETE, NOW)), null, false);
        }
        public RetentionMutationResult apply(RetentionCleanupContext context, RetentionAction action, List<Long> ids) {
            applied.addAll(ids);
            return RetentionMutationResult.deleted(ids.size());
        }
    }
}
