package io.saasforge.agent.application.telemetry;

import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.port.AgentMetrics;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AgentRunTelemetryTest {
    @ParameterizedTest
    @ValueSource(strings = {"RUN_STARTED", "RUN_RESUMED"})
    void runningTransitionPreservesItsMeasuredOutcome(String event) {
        var metrics = mock(AgentMetrics.class);
        new AgentRunTelemetry(metrics).transition(run(AgentRunStatus.RUNNING), event, null);
        verify(metrics).recordRunTransition("RUNNING", event.equals("RUN_STARTED") ? "started" : "resumed");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void transitionMetricsRequireCommit(boolean commit) {
        var metrics = mock(AgentMetrics.class);
        TransactionSynchronizationManager.initSynchronization();
        try {
            new AgentRunTelemetry(metrics).transition(run(AgentRunStatus.SUCCEEDED), "RUN_SUCCEEDED", null);
            verifyNoInteractions(metrics);
            for (var synchronization : TransactionSynchronizationManager.getSynchronizations()) {
                if (commit) synchronization.afterCommit();
                synchronization.afterCompletion(commit
                        ? TransactionSynchronization.STATUS_COMMITTED
                        : TransactionSynchronization.STATUS_ROLLED_BACK);
            }
            if (commit) verify(metrics).recordRunTransition("SUCCEEDED", "succeeded");
            else verifyNoInteractions(metrics);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void rejectsCallerFromAnotherAppOrTenantBeforeMeasuring(boolean anotherApp) {
        var metrics = mock(AgentMetrics.class);
        assertThatThrownBy(() -> new AgentRunTelemetry(metrics).transition(run(AgentRunStatus.RUNNING),
                "RUN_STARTED", caller(anotherApp ? 23L : 22L, anotherApp ? 11L : 12L)))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("AGENT_RUN_SCOPE_MISMATCH");
        verifyNoInteractions(metrics);
    }

    private static AgentRun run(AgentRunStatus status) {
        var run = mock(AgentRun.class);
        when(run.scope()).thenReturn(new AgentRuntimeScope(11L, 22L));
        when(run.asyncJobId()).thenReturn(44L);
        when(run.status()).thenReturn(status);
        return run;
    }

    private static SecurityContext caller(Long appId, Long tenantId) {
        return new SecurityContext(new TenantContext(tenantId, "admin", "ADMIN", "Admin", 1L),
                new AppContext(appId, "app", "App", 1L),
                new SecurityActor(PrincipalType.SYS_USER, 501L, "Admin", "INTERNAL"),
                Set.of(), Set.of(), List.of(), "trace").withSessionId(9001L);
    }
}
