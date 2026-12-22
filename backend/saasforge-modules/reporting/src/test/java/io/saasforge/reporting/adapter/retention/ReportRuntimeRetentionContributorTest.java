package io.saasforge.reporting.adapter.retention;

import io.saasforge.reporting.application.port.ReportExecutionRepository;
import io.saasforge.reporting.application.port.ReportResultSnapshotRepository;
import io.saasforge.reporting.domain.execution.ReportExecution;
import io.saasforge.reporting.domain.execution.ReportExecutionStatus;
import io.saasforge.reporting.domain.execution.ReportParameterEnvelope;
import io.saasforge.reporting.domain.execution.ReportResultSnapshot;
import io.saasforge.reporting.domain.execution.ReportSnapshotStorageType;
import io.saasforge.reporting.domain.execution.ReportTriggerType;
import io.saasforge.retention.adapter.metrics.DataRetentionMetrics;
import io.saasforge.retention.application.DataRetentionProperties;
import io.saasforge.retention.application.RetentionCleanupCoordinator;
import io.saasforge.retention.application.RetentionPolicyRegistry;
import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCandidateBatch;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionCursor;
import io.saasforge.retention.core.RetentionRunRequest;
import io.saasforge.retention.core.RetentionRunSummary;
import io.saasforge.retention.core.RetentionTenantPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReportRuntimeRetentionContributorTest {

    private static final Instant NOW = Instant.parse("2026-08-21T12:00:00Z");
    private static final Instant CUTOFF = NOW.minus(Duration.ofDays(2555));

    private ReportExecutionRepository executions;
    private ReportResultSnapshotRepository snapshots;
    private RecordingTransactions transactions;
    private io.saasforge.reporting.application.port.ReportFilePort files;
    private ReportRuntimeRetentionContributor contributor;

    @BeforeEach
    void setUp() {
        executions = mock(ReportExecutionRepository.class);
        snapshots = mock(ReportResultSnapshotRepository.class);
        transactions = new RecordingTransactions();
        files = mock(io.saasforge.reporting.application.port.ReportFilePort.class);
        contributor = new ReportRuntimeRetentionContributor(executions, snapshots, () -> files, transactions);
    }

    @Test
    void policyUsesRequiredRuntimeAgesAndOrdering() {
        assertThat(contributor.targetCode()).isEqualTo("report-runtime");
        assertThat(contributor.order()).isEqualTo(860);
        assertThat(contributor.policy().action()).isEqualTo(RetentionAction.DELETE);
        assertThat(contributor.policy().defaultAge()).isEqualTo(Duration.ofDays(2555));
        assertThat(contributor.policy().minimumAge()).isEqualTo(Duration.ofDays(365));
    }

    @Test
    void pagesTerminalExecutionsByFinishedAtAndId() {
        RetentionCursor cursor = new RetentionCursor(CUTOFF.minusSeconds(20), 40L);
        when(executions.findRetentionCandidates(1L, 10L, CUTOFF,
                cursor.eligibleAt(), cursor.resourceId(), 2))
                .thenReturn(List.of(terminal(41L, CUTOFF.minusSeconds(10)), terminal(42L, CUTOFF.minusSeconds(2))));

        RetentionCandidateBatch batch = contributor.findCandidates(context(), cursor, 2);

        assertThat(batch.candidates()).extracting(candidate -> candidate.resourceId())
                .containsExactly(41L, 42L);
        assertThat(batch.nextCursor()).isEqualTo(new RetentionCursor(CUTOFF, 42L));
        assertThat(batch.hasMore()).isTrue();
    }

    @Test
    void retentionDeletesSnapshotBeforeTerminalExecution() {
        ReportExecution terminal = terminal(41L, CUTOFF.minusSeconds(10));
        ReportResultSnapshot snapshot = mock(ReportResultSnapshot.class);
        when(executions.findRetentionCandidateForUpdate(1L, 10L, 41L, CUTOFF)).thenReturn(Optional.of(terminal));
        when(snapshots.findByExecutionForUpdate(1L, 10L, 41L)).thenReturn(Optional.of(snapshot));
        when(snapshot.storageType()).thenReturn(ReportSnapshotStorageType.INLINE);
        when(snapshot.createdAt()).thenReturn(CUTOFF.minusSeconds(5));
        when(snapshots.deleteInlineByExecutionIds(1L, 10L, List.of(41L), CUTOFF)).thenReturn(1);
        when(executions.deleteTerminalWithoutSnapshot(1L, 10L, List.of(41L), CUTOFF)).thenReturn(1);

        assertThat(contributor.apply(context(), RetentionAction.DELETE, List.of(41L)).deletedCount())
                .isEqualTo(1);

        InOrder ordered = inOrder(snapshots, executions);
        ordered.verify(snapshots).deleteInlineByExecutionIds(1L, 10L, List.of(41L), CUTOFF);
        ordered.verify(executions).deleteTerminalWithoutSnapshot(1L, 10L, List.of(41L), CUTOFF);
        assertThat(transactions.commitCount()).isEqualTo(1);
    }

    @Test
    void coordinatorAcceptsInlineSnapshotCleanupAsOneLogicalExecutionMutation() {
        ReportExecution terminal = terminal(41L, CUTOFF.minusSeconds(10));
        ReportResultSnapshot snapshot = mock(ReportResultSnapshot.class);
        when(executions.findRetentionCandidates(1L, 10L, CUTOFF, null, null, 100))
                .thenReturn(List.of(terminal));
        when(executions.findRetentionCandidateForUpdate(1L, 10L, 41L, CUTOFF)).thenReturn(Optional.of(terminal));
        when(snapshots.findByExecutionForUpdate(1L, 10L, 41L)).thenReturn(Optional.of(snapshot));
        when(snapshot.storageType()).thenReturn(ReportSnapshotStorageType.INLINE);
        when(snapshot.createdAt()).thenReturn(CUTOFF.minusSeconds(5));
        when(snapshots.deleteInlineByExecutionIds(1L, 10L, List.of(41L), CUTOFF)).thenReturn(1);
        when(executions.deleteTerminalWithoutSnapshot(1L, 10L, List.of(41L), CUTOFF)).thenReturn(1);
        RetentionCleanupCoordinator coordinator = coordinator(contributor);

        RetentionRunSummary summary = coordinator.run(new RetentionRunRequest(false, Set.of("report-runtime")), io.saasforge.security.ExecutionScope.APP, 1L, 900L);

        assertThat(summary.failedTargetCount()).isZero();
        assertThat(summary.deletedCount()).isEqualTo(1);
        assertThat(summary.targets().get("report-runtime").deletedCount()).isEqualTo(1);
    }

    @Test
    void staleNonterminalAndRecentlyCreatedSnapshotsAreRecheckedAndSkipped() {
        ReportExecution running = terminal(41L, CUTOFF.minusSeconds(10));
        running = new ReportExecution(
                running.id(), running.sourceAppId(), running.tenantId(), running.reportDefinitionId(),
                running.reportVersionId(), running.requestedBy(), running.executionPrincipalId(),
                running.asyncJobId(), running.idempotencyKey(), running.triggerType(), running.parameterEnvelope(),
                running.parameterDigest(), running.dataScopeDigest(), running.securityDigest(),
                running.compiledPlanDigest(), ReportExecutionStatus.RUNNING, running.submittedAt(),
                running.startedAt(), null, null, null, null, running.versionNo(), 900L);
        ReportResultSnapshot fileBacked = mock(ReportResultSnapshot.class);
        when(executions.findRetentionCandidateForUpdate(1L, 10L, 41L, CUTOFF)).thenReturn(Optional.of(running));
        when(executions.findRetentionCandidateForUpdate(1L, 10L, 42L, CUTOFF))
                .thenReturn(Optional.of(terminal(42L, CUTOFF.minusSeconds(5))));
        when(snapshots.findByExecutionForUpdate(1L, 10L, 42L)).thenReturn(Optional.of(fileBacked));
        when(fileBacked.storageType()).thenReturn(ReportSnapshotStorageType.FILE_BACKED);
        when(fileBacked.createdAt()).thenReturn(CUTOFF.plusSeconds(1));

        assertThat(contributor.apply(context(), RetentionAction.DELETE, List.of(41L, 42L)).deletedCount())
                .isZero();

        verify(snapshots, never()).deleteInlineByExecutionIds(any(), any(), any(), any());
        verify(executions, never()).deleteTerminalWithoutSnapshot(any(), any(), any(), any());
    }

    @Test
    void fileBackedSnapshotsAreReclaimedBeforeTheirExecutions() {
        ReportExecution terminal = terminal(41L, CUTOFF.minusSeconds(10));
        ReportResultSnapshot snapshot = mock(ReportResultSnapshot.class);
        when(executions.findRetentionCandidateForUpdate(1L, 10L, 41L, CUTOFF)).thenReturn(Optional.of(terminal));
        when(snapshots.findByExecutionForUpdate(1L, 10L, 41L)).thenReturn(Optional.of(snapshot));
        when(snapshot.id()).thenReturn(411L);
        when(snapshot.storageType()).thenReturn(ReportSnapshotStorageType.FILE_BACKED);
        when(snapshot.createdAt()).thenReturn(CUTOFF.minusSeconds(5));
        when(snapshots.deleteByIds(1L, 10L, List.of(411L), CUTOFF)).thenReturn(1);
        when(executions.deleteTerminalWithoutSnapshot(1L, 10L, List.of(41L), CUTOFF)).thenReturn(1);
        assertThat(contributor.apply(context(), RetentionAction.DELETE, List.of(41L)).deletedCount()).isEqualTo(1);
        var order = inOrder(files, snapshots, executions);
        order.verify(files).deleteSnapshotPayload(new io.saasforge.reporting.application.port.ReportFilePort.DeleteRequest(1L, 10L, 411L, 900L));
        order.verify(snapshots).deleteByIds(1L, 10L, List.of(411L), CUTOFF);
        order.verify(executions).deleteTerminalWithoutSnapshot(1L, 10L, List.of(41L), CUTOFF);
    }

    @Test
    void aRecentlyFinishedExecutionIsRetainedEvenWhenSubmittedBeforeTheCutoff() {
        var execution = ReportExecution.queue(41L, 1L, 10L, 100L, 200L, 17L, 17L, 600L,
                "retention-recent-finish", ReportTriggerType.API, new ReportParameterEnvelope(Map.of()),
                "parameter-digest", "scope-digest", "security-digest", "plan-digest", CUTOFF.minusSeconds(100), 900L)
                .start(600L, CUTOFF.minusSeconds(50)).succeed(CUTOFF.plusSeconds(1));
        when(executions.findRetentionCandidateForUpdate(1L, 10L, 41L, CUTOFF)).thenReturn(Optional.of(execution));
        when(executions.deleteTerminalWithoutSnapshot(1L, 10L, List.of(41L), CUTOFF)).thenReturn(1);
        assertThat(contributor.apply(context(), RetentionAction.DELETE, List.of(41L)).deletedCount()).isZero();
    }

    @Test
    void deletionFailureRollsBackTheWholeApplyBatch() {
        ReportExecution terminal = terminal(41L, CUTOFF.minusSeconds(10));
        when(executions.findRetentionCandidateForUpdate(1L, 10L, 41L, CUTOFF)).thenReturn(Optional.of(terminal));
        when(snapshots.findByExecutionForUpdate(1L, 10L, 41L)).thenReturn(Optional.empty());
        when(executions.deleteTerminalWithoutSnapshot(1L, 10L, List.of(41L), CUTOFF))
                .thenThrow(new IllegalStateException("delete failed"));

        assertThatThrownBy(() -> contributor.apply(context(), RetentionAction.DELETE, List.of(41L)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("delete failed");
        assertThat(transactions.rollbackCount()).isEqualTo(1);
        assertThat(transactions.commitCount()).isZero();
    }

    private static RetentionCleanupContext context() {
        return new RetentionCleanupContext(10L, 1L, 900L, NOW, CUTOFF, false, io.saasforge.retention.core.RetentionResourceScope.APP);
    }

    private static RetentionCleanupCoordinator coordinator(ReportRuntimeRetentionContributor contributor) {
        DataRetentionProperties properties = new DataRetentionProperties();
        properties.setBatchSize(100);
        properties.setMaxRowsPerRun(100);
        var progress = mock(io.saasforge.retention.application.RetentionScanProgressStore.class);
        var execution = new io.saasforge.retention.application.RetentionJobExecution(
                io.saasforge.security.ExecutionScope.APP, 1L, 1L, 900L, 1, NOW);
        when(progress.execution(io.saasforge.security.ExecutionScope.APP, 1L, 900L)).thenReturn(execution);
        when(progress.load(any(), any())).thenReturn(
                io.saasforge.retention.application.RetentionScanProgressStore.Position.initial());

        return new RetentionCleanupCoordinator(
                new RetentionPolicyRegistry(List.of(contributor), properties),
                (afterTenantId, limit) -> afterTenantId == null
                        ? new RetentionTenantPage(List.of(10L), null, false)
                        : new RetentionTenantPage(List.of(), null, false),
                (tenantId) -> List.of(1L),
                (context, target, ids, now) -> Set.of(),
                List.of(),
                properties,
                Clock.fixed(NOW, ZoneOffset.UTC),
                transactionManager(),
                DataRetentionMetrics.noop(),
                mock(io.saasforge.retention.application.RetentionExecutionLock.class),
                progress
        );
    }

    private static PlatformTransactionManager transactionManager() {
        PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
        when(manager.getTransaction(any(TransactionDefinition.class))).thenReturn(mock(TransactionStatus.class));
        return manager;
    }

    private static ReportExecution terminal(Long id, Instant submittedAt) {
        return ReportExecution.queue(
                        id, 1L, 10L, 100L, 200L, 17L, 17L, 600L,
                        "retention-" + id, ReportTriggerType.API,
                        new ReportParameterEnvelope(Map.of()),
                        "parameter-digest", "scope-digest", "security-digest", "plan-digest", submittedAt, 900L)
                .start(600L, submittedAt.plusSeconds(1))
                .succeed(submittedAt.plusSeconds(2));
    }

    private static final class RecordingTransactions implements TransactionOperations {
        private final AtomicInteger commits = new AtomicInteger();
        private final AtomicInteger rollbacks = new AtomicInteger();

        @Override
        public <T> T execute(org.springframework.transaction.support.TransactionCallback<T> action) {
            try {
                T result = action.doInTransaction(mock(TransactionStatus.class));
                commits.incrementAndGet();
                return result;
            } catch (RuntimeException exception) {
                rollbacks.incrementAndGet();
                throw exception;
            }
        }

        int commitCount() {
            return commits.get();
        }

        int rollbackCount() {
            return rollbacks.get();
        }
    }
}
