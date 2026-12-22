package io.saasforge.reporting.domain.execution;

import io.saasforge.reporting.domain.formula.ReportScalar;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReportExecutionLifecycleTest {

    private static final Instant NOW = Instant.parse("2026-08-21T12:00:00Z");

    @Test
    void executionStateCanOnlyAdvanceThroughTheApprovedGraph() {
        ReportExecution queued = queuedExecution();
        ReportExecution running = queued.start(queued.asyncJobId(), NOW);
        ReportExecution succeeded = running.succeed(NOW.plusSeconds(3));

        assertThat(succeeded.status()).isEqualTo(ReportExecutionStatus.SUCCEEDED);
        assertThatThrownBy(() -> succeeded.fail("REPORT_FAILED", "failed", NOW.plusSeconds(4)))
                .hasMessage("SUCCEEDED ReportExecution is terminal");
    }

    @Test
    void eachPersistedLifecycleTransitionAdvancesTheOptimisticVersion() {
        ReportExecution queued = queuedExecution();
        ReportExecution running = queued.start(queued.asyncJobId(), NOW);
        ReportExecution succeeded = running.succeed(NOW.plusSeconds(1));

        assertThat(queued.versionNo()).isZero();
        assertThat(running.versionNo()).isEqualTo(1);
        assertThat(succeeded.versionNo()).isEqualTo(2);
        assertThat(succeeded.attachSnapshot(900L).versionNo()).isEqualTo(2);
    }

    @Test
    void parameterEnvelopeKeepsSubmittedValues() {
        ReportParameterEnvelope envelope = new ReportParameterEnvelope(
                Map.of("period", ReportScalar.text("2026-08")));

        assertThat(envelope.values()).containsEntry("period", ReportScalar.text("2026-08"));
    }

    @Test
    void queuedExecutionCanBeCancelledAndCancellationIsIdempotent() {
        ReportExecution cancelled = queuedExecution().cancel(NOW.plusSeconds(1));

        assertThat(cancelled.status()).isEqualTo(ReportExecutionStatus.CANCELLED);
        assertThat(cancelled.cancel(NOW.plusSeconds(2))).isSameAs(cancelled);
    }

    @Test
    void runningExecutionCanFailWithBoundedMessageAndRequiresItsSubmittedAsyncJob() {
        ReportExecution queued = queuedExecution();

        assertThatThrownBy(() -> queued.start(999L, NOW)).hasMessage("asyncJobId does not match queued execution");

        ReportExecution failed = queued.start(queued.asyncJobId(), NOW)
                .fail("REPORT_FAILED", "x".repeat(600), NOW.plusSeconds(1));

        assertThat(failed.status()).isEqualTo(ReportExecutionStatus.FAILED);
        assertThat(failed.errorMessage()).hasSize(500);
    }

    @Test
    void succeededExecutionAcceptsOnlyOneSnapshotAttachment() {
        ReportExecution succeeded = queuedExecution().start(700L, NOW).succeed(NOW.plusSeconds(1));
        ReportExecution attached = succeeded.attachSnapshot(900L);

        assertThat(attached.snapshotId()).isEqualTo(900L);
        assertThatThrownBy(() -> attached.attachSnapshot(901L))
                .hasMessage("Report execution already has a snapshot");
    }

    static ReportExecution queuedExecution() {
        return ReportExecution.queue(300L, 20L, 30L, 10L, 100L, 7001L, 7002L, 700L, "report-test-" + 300L, ReportTriggerType.MANUAL, new ReportParameterEnvelope(Map.of("period", ReportScalar.text("2026-08"))), "parameters", "scope", "security", "compiled-plan-test", NOW, 900L);
    }
}
