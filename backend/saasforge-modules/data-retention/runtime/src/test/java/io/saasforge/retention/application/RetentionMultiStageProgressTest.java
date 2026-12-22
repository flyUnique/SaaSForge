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

class RetentionMultiStageProgressTest {
    private static final Instant NOW = Instant.parse("2026-10-16T00:00:00Z");
    private final InMemoryRetentionInfrastructure infrastructure = new InMemoryRetentionInfrastructure();
    private final List<String> examined = new ArrayList<>();
    private final List<String> applied = new ArrayList<>();
    private String failingStage;

    @Test void heldPrefixCannotStarveLaterStagesOrTenantsAndRoundEventuallyResets() {
        var stages = List.of(stage("payload", "resource", 1), stage("history", "resource", 2));
        for (int run = 0; run < 12; run++) {
            coordinator(stages, 1, true).run(new RetentionRunRequest(false, Set.of()), ExecutionScope.PLATFORM, null, 99L);
        }
        assertThat(examined).containsExactly("payload:101", "payload:102", "payload:103", "payload:201", "payload:202", "payload:203",
                "history:101", "history:102", "history:103", "history:201", "history:202", "history:203");
        coordinator(stages, 1, true).run(new RetentionRunRequest(false, Set.of()), ExecutionScope.PLATFORM, null, 200L);
        assertThat(examined.getLast()).isEqualTo("payload:101");
    }

    @Test void failedStageStopsLaterStagesOfTheResourceAndRetriesItWithoutDroppingCandidateBudget() {
        var stages = List.of(stage("payload", "resource", 1), stage("history", "resource", 2));
        failingStage = "payload";
        var failed = coordinator(stages, 10, false).run(new RetentionRunRequest(false, Set.of()), ExecutionScope.PLATFORM, null, 99L);
        assertThat(failed.candidateCount()).isEqualTo(1);
        assertThat(failed.failedTargetCount()).isEqualTo(1);
        assertThat(applied).isEmpty();
        assertThat(examined).containsExactly("payload:101");
        failingStage = null;
        coordinator(stages, 1, false).run(new RetentionRunRequest(false, Set.of()), ExecutionScope.PLATFORM, null, 99L);
        assertThat(examined).containsExactly("payload:101", "payload:101");
        assertThat(applied).containsExactly("payload:101");
    }

    @Test void completingAManualResourceSelectionDoesNotResetAnotherResourcesPartialCheckpoint() {
        var stages = List.of(stage("a", "resource-a", 1), stage("b", "resource-b", 2));
        coordinator(stages, 1, true).run(new RetentionRunRequest(false, Set.of()), ExecutionScope.PLATFORM, null, 99L);
        coordinator(stages, 10, true).run(new RetentionRunRequest(false, Set.of("resource-b")), ExecutionScope.PLATFORM, null, 100L);
        coordinator(stages, 1, true).run(new RetentionRunRequest(false, Set.of()), ExecutionScope.PLATFORM, null, 99L);
        assertThat(examined.getFirst()).isEqualTo("a:101");
        assertThat(examined.getLast()).isEqualTo("a:102");
    }

    private RetentionCleanupContributor stage(String code, String resource, int order) {
        return new RetentionCleanupContributor() {
            public String targetCode() { return code; }
            public String resourceTargetCode() { return resource; }
            public int order() { return order; }
            public RetentionPolicyView policy() {
                return new RetentionPolicyView(code, order, RetentionAction.DELETE, Duration.ZERO, Duration.ZERO, true);
            }
            public RetentionCandidateBatch findCandidates(RetentionCleanupContext context, RetentionCursor cursor, int limit) {
                long next = cursor == null ? context.tenantId() * 100 + 1 : cursor.resourceId() + 1;
                long end = context.tenantId() * 100 + 3;
                if (next > end) { return RetentionCandidateBatch.empty(); }
                examined.add(code + ":" + next);
                return new RetentionCandidateBatch(List.of(new RetentionCandidate(next, RetentionAction.DELETE, NOW)),
                        new RetentionCursor(NOW, next), next < end);
            }
            public RetentionMutationResult apply(RetentionCleanupContext context, RetentionAction action, List<Long> ids) {
                if (code.equals(failingStage)) { throw new IllegalStateException("synthetic stage failure"); }
                ids.forEach(id -> applied.add(code + ":" + id));
                return RetentionMutationResult.deleted(ids.size());
            }
        };
    }
    private RetentionCleanupCoordinator coordinator(List<RetentionCleanupContributor> stages, int budget, boolean held) {
        var settings = new DataRetentionProperties();
        settings.setBatchSize(1);
        settings.setMaxRowsPerRun(budget);
        PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
        when(transactions.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        return new RetentionCleanupCoordinator(new RetentionPolicyRegistry(stages, settings),
                (after, limit) -> new RetentionTenantPage(List.of(1L, 2L).stream().filter(id -> after == null || id > after).toList(), null, false), tenant -> List.of(),
                (context, target, ids, now) -> held ? ids : Set.of(), List.of(), settings,
                Clock.fixed(NOW, ZoneOffset.UTC), transactions, DataRetentionMetrics.noop(), infrastructure, infrastructure);
    }
}
